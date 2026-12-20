"""Lambda handler for POST /reconcile (SANDBOX / SIMULATED)."""

from __future__ import annotations

import json
from typing import Any

from botocore.exceptions import ClientError

from common import (
    error_response,
    json_response,
    parse_json_body,
    publish_alert,
    require_int,
    require_non_empty_str,
    spent_nonces_table,
    to_python,
    utc_now_iso,
    vouchers_table,
)
from crypto_vault import (
    CryptoVaultError,
    HopLimitExceededError,
    compute_nonce_hash,
    validate_hop_chain,
    verify_transfer_signature,
)


def _record_replay_attempt(v_table: Any, voucher_id: str) -> None:
    """Increment blocked_replay_count on the voucher when a replay is blocked."""
    try:
        v_table.update_item(
            Key={"voucher_id": voucher_id},
            UpdateExpression=(
                "SET blocked_replay_count = if_not_exists(blocked_replay_count, :zero) + :one, "
                "updated_at = :now"
            ),
            ExpressionAttributeValues={":zero": 0, ":one": 1, ":now": utc_now_iso()},
        )
    except ClientError:
        pass


def _process_single_transfer(
    transfer: Any,
    holder_id: str,
    v_table: Any,
    s_table: Any,
) -> dict[str, Any]:
    """Validate, verify, and conditionally settle one offline transfer."""
    if not isinstance(transfer, dict):
        return {
            "status": "REJECTED",
            "code": "INVALID_TRANSFER",
            "http_status": 400,
            "message": "Transfer entry must be an object",
        }

    try:
        voucher_id = require_non_empty_str(transfer, "voucher_id")
        nonce = require_non_empty_str(transfer, "nonce")
        amount_inr = require_int(transfer, "amount_inr", min_val=1)
        signature = require_non_empty_str(transfer, "signature")
        hop_chain = validate_hop_chain(transfer.get("hop_chain"))
        nonce_hash = compute_nonce_hash(nonce)
    except HopLimitExceededError as exc:
        return {
            "voucher_id": transfer.get("voucher_id"),
            "status": "REJECTED",
            "code": "HOP_LIMIT_EXCEEDED",
            "http_status": 400,
            "message": str(exc),
        }
    except (ValueError, CryptoVaultError) as exc:
        return {
            "voucher_id": transfer.get("voucher_id"),
            "status": "REJECTED",
            "code": "INVALID_TRANSFER",
            "http_status": 400,
            "message": str(exc),
        }

    signer_pem = transfer.get("signer_public_key_pem")
    if not verify_transfer_signature(
        voucher_id=voucher_id,
        nonce=nonce,
        hop_chain=hop_chain,
        amount_inr=amount_inr,
        signature_b64=signature,
        public_key_pem=signer_pem if isinstance(signer_pem, str) and signer_pem.strip() else None,
    ):
        return {
            "voucher_id": voucher_id,
            "nonce_hash": nonce_hash,
            "status": "REJECTED",
            "code": "INVALID_SIGNATURE",
            "http_status": 400,
            "message": "ECDSA P-256 signature verification failed",
        }

    voucher_resp = v_table.get_item(Key={"voucher_id": voucher_id})
    voucher = to_python(voucher_resp.get("Item"))
    if not voucher:
        return {
            "voucher_id": voucher_id,
            "nonce_hash": nonce_hash,
            "status": "REJECTED",
            "code": "VOUCHER_NOT_FOUND",
            "http_status": 404,
            "message": f"Voucher {voucher_id} not found",
        }

    voucher_holder = voucher.get("holder_id")
    is_original_holder = voucher_holder == holder_id
    is_multihop_recipient = (
        len(hop_chain) >= 2
        and hop_chain[0] == voucher_holder
        and hop_chain[-1] == holder_id
    )
    if not (is_original_holder or is_multihop_recipient):
        return {
            "voucher_id": voucher_id,
            "nonce_hash": nonce_hash,
            "status": "REJECTED",
            "code": "HOLDER_MISMATCH",
            "http_status": 403,
            "message": "Reconciling holder is neither voucher minter nor final hop recipient",
        }

    leaves = json.loads(voucher.get("leaves_json", "[]"))
    valid_nonces = {leaf.get("nonce") for leaf in leaves}
    if nonce not in valid_nonces:
        return {
            "voucher_id": voucher_id,
            "nonce_hash": nonce_hash,
            "status": "REJECTED",
            "code": "UNKNOWN_LEAF_NONCE",
            "http_status": 400,
            "message": "Nonce does not belong to voucher Merkle leaves",
        }

    spent_so_far = int(voucher.get("spent_amount_inr", 0))
    total_voucher_inr = int(voucher.get("amount_inr", 0))
    if spent_so_far + amount_inr > total_voucher_inr:
        return {
            "voucher_id": voucher_id,
            "nonce_hash": nonce_hash,
            "status": "REJECTED",
            "code": "INSUFFICIENT_VOUCHER_BALANCE",
            "http_status": 400,
            "message": "Transfer exceeds remaining unspent voucher balance",
        }

    settled_at = utc_now_iso()
    try:
        s_table.put_item(
            Item={
                "nonce_hash": nonce_hash,
                "voucher_id": voucher_id,
                "holder_id": holder_id,
                "amount_inr": amount_inr,
                "hop_chain": hop_chain,
                "settled_at": settled_at,
                "sandbox_mode": True,
            },
            ConditionExpression="attribute_not_exists(nonce_hash)",
        )
    except ClientError as exc:
        if exc.response.get("Error", {}).get("Code") == "ConditionalCheckFailedException":
            _record_replay_attempt(v_table, voucher_id)
            return {
                "voucher_id": voucher_id,
                "nonce_hash": nonce_hash,
                "amount_inr": amount_inr,
                "hop_chain": hop_chain,
                "status": "REPLAY_BLOCKED",
                "code": "REPLAY_BLOCKED",
                "http_status": 409,
                "message": "Double-spend or screenshot replay blocked atomically",
            }
        raise

    new_spent = spent_so_far + amount_inr
    new_status = "SETTLED" if new_spent >= total_voucher_inr else "PARTIAL"
    new_hop_count = max(int(voucher.get("hop_count", 0)), len(hop_chain))
    v_table.update_item(
        Key={"voucher_id": voucher_id},
        UpdateExpression=(
            "SET spent_amount_inr = :spent, #st = :st, hop_count = :hops, updated_at = :now"
        ),
        ExpressionAttributeNames={"#st": "status"},
        ExpressionAttributeValues={
            ":spent": new_spent,
            ":st": new_status,
            ":hops": new_hop_count,
            ":now": settled_at,
        },
    )

    return {
        "voucher_id": voucher_id,
        "nonce_hash": nonce_hash,
        "amount_inr": amount_inr,
        "hop_chain": hop_chain,
        "hop_count": len(hop_chain),
        "voucher_status": new_status,
        "settled_at": settled_at,
        "status": "ACCEPTED",
        "http_status": 200,
    }


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Reconcile a batch of offline multi-hop transfers with atomic replay blocking."""
    try:
        body = parse_json_body(event)
        holder_id = require_non_empty_str(body, "holder_id")
        transfers = body.get("transfers")
        if not isinstance(transfers, list) or not transfers:
            raise ValueError("transfers must be a non-empty list")
    except (ValueError, json.JSONDecodeError) as exc:
        return error_response(400, "INVALID_RECONCILE_REQUEST", str(exc))

    v_table = vouchers_table()
    s_table = spent_nonces_table()
    results = [
        _process_single_transfer(item, holder_id, v_table, s_table) for item in transfers
    ]

    accepted = [r for r in results if r["status"] == "ACCEPTED"]
    replayed = [r for r in results if r["status"] == "REPLAY_BLOCKED"]
    rejected = [r for r in results if r["status"] == "REJECTED"]
    settled_inr = sum(int(r.get("amount_inr", 0)) for r in accepted)

    alert = publish_alert(
        "OptiMint Sandbox Reconcile Summary",
        {
            "event": "RECONCILE_SUMMARY",
            "holder_id": holder_id,
            "accepted_count": len(accepted),
            "replayed_blocked_count": len(replayed),
            "rejected_count": len(rejected),
            "settled_inr": settled_inr,
        },
    )

    if replayed and not accepted:
        top_status = 409
    elif replayed:
        top_status = 409
    elif rejected and not accepted:
        top_status = 400
    else:
        top_status = 200

    return json_response(
        top_status,
        {
            "holder_id": holder_id,
            "accepted_count": len(accepted),
            "replay_blocked_count": len(replayed),
            "rejected_count": len(rejected),
            "settled_inr": settled_inr,
            "results": results,
            "sns_alert": alert,
        },
    )
