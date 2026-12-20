"""Lambda handler for POST /bills/pay (SANDBOX / SIMULATED)."""

from __future__ import annotations

import json
from typing import Any

from botocore.exceptions import ClientError

from common import (
    bills_sweeps_table,
    error_response,
    json_response,
    parse_json_body,
    publish_alert,
    require_non_empty_str,
    spent_nonces_table,
    to_python,
    utc_now_iso,
    vouchers_table,
)
from crypto_vault import CryptoVaultError, compute_nonce_hash

_VALID_CHANNELS = {"WATCH", "DASHBOARD", "OPTIBEAM_OFFLINE"}


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Settle a simulated due bill via watch, dashboard, or OptiBeam offline."""
    try:
        body = parse_json_body(event)
        item_id = require_non_empty_str(body, "item_id")
        holder_id = require_non_empty_str(body, "holder_id")
        channel = require_non_empty_str(body, "channel").upper()
        if channel not in _VALID_CHANNELS:
            raise ValueError(f"channel must be one of {sorted(_VALID_CHANNELS)}")
        nonce = body.get("nonce")
        voucher_id = body.get("voucher_id")
    except (ValueError, json.JSONDecodeError) as exc:
        return error_response(400, "INVALID_BILL_PAY_REQUEST", str(exc))

    b_table = bills_sweeps_table()
    bill_resp = b_table.get_item(Key={"item_id": item_id})
    bill = to_python(bill_resp.get("Item"))
    if not bill or bill.get("kind") != "DUE_BILL":
        return error_response(404, "BILL_NOT_FOUND", f"Due bill {item_id} not found")
    if bill.get("holder_id") != holder_id:
        return error_response(403, "HOLDER_MISMATCH", "Bill belongs to a different holder_id")
    if bill.get("status") == "PAID":
        return error_response(409, "BILL_ALREADY_PAID", f"Bill {item_id} is already PAID")

    now = utc_now_iso()
    burned_nonce_hash = None
    if isinstance(nonce, str) and nonce.strip():
        try:
            burned_nonce_hash = compute_nonce_hash(nonce)
        except CryptoVaultError as exc:
            return error_response(400, "INVALID_NONCE", str(exc))

        try:
            spent_nonces_table().put_item(
                Item={
                    "nonce_hash": burned_nonce_hash,
                    "voucher_id": voucher_id or f"bill-offline-{item_id}",
                    "holder_id": holder_id,
                    "amount_inr": int(bill.get("amount_inr", 0)),
                    "hop_chain": [holder_id, f"BILL:{channel}"],
                    "settled_at": now,
                    "sandbox_mode": True,
                },
                ConditionExpression="attribute_not_exists(nonce_hash)",
            )
        except ClientError as exc:
            if exc.response.get("Error", {}).get("Code") == "ConditionalCheckFailedException":
                return error_response(
                    409,
                    "REPLAY_BLOCKED",
                    "Offline bill settlement nonce has already been spent",
                    {"nonce_hash": burned_nonce_hash},
                )
            raise

        if isinstance(voucher_id, str) and voucher_id.strip():
            v_table = vouchers_table()
            v_item = to_python(v_table.get_item(Key={"voucher_id": voucher_id}).get("Item"))
            if v_item and v_item.get("holder_id") == holder_id:
                new_spent = int(v_item.get("spent_amount_inr", 0)) + int(
                    bill.get("amount_inr", 0)
                )
                new_status = (
                    "SETTLED"
                    if new_spent >= int(v_item.get("amount_inr", 0))
                    else "PARTIAL"
                )
                v_table.update_item(
                    Key={"voucher_id": voucher_id},
                    UpdateExpression="SET spent_amount_inr = :s, #st = :st, updated_at = :now",
                    ExpressionAttributeNames={"#st": "status"},
                    ExpressionAttributeValues={
                        ":s": new_spent,
                        ":st": new_status,
                        ":now": now,
                    },
                )

    b_table.update_item(
        Key={"item_id": item_id},
        UpdateExpression=(
            "SET #st = :paid, paid_channel = :ch, watch_notified = :wn, updated_at = :now"
        ),
        ExpressionAttributeNames={"#st": "status"},
        ExpressionAttributeValues={
            ":paid": "PAID",
            ":ch": channel,
            ":wn": True,
            ":now": now,
        },
    )
    updated_bill = to_python(b_table.get_item(Key={"item_id": item_id}).get("Item"))

    alert = publish_alert(
        "OptiMint Sandbox Bill Paid",
        {
            "event": "BILL_PAID",
            "item_id": item_id,
            "holder_id": holder_id,
            "channel": channel,
            "amount_inr": updated_bill.get("amount_inr"),
            "burned_nonce_hash": burned_nonce_hash,
        },
    )

    return json_response(
        200,
        {
            "bill": updated_bill,
            "burned_nonce_hash": burned_nonce_hash,
            "sns_alert": alert,
        },
    )
