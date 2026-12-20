"""Lambda handler for POST /mint (SANDBOX / SIMULATED)."""

from __future__ import annotations

import json
from typing import Any

from common import (
    error_response,
    json_response,
    parse_json_body,
    require_int,
    require_non_empty_str,
    utc_now_iso,
    vouchers_table,
)
from crypto_vault import CryptoVaultError, MAX_MINT_INR, mint_atomic_voucher


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Mint atomic ₹1 Merkle leaves for a holder."""
    try:
        body = parse_json_body(event)
        holder_id = require_non_empty_str(body, "holder_id")
        amount_inr = require_int(body, "amount_inr", min_val=1, max_val=MAX_MINT_INR)
        bundle = mint_atomic_voucher(holder_id=holder_id, amount_inr=amount_inr)
    except (ValueError, json.JSONDecodeError, CryptoVaultError) as exc:
        return error_response(400, "INVALID_MINT_REQUEST", str(exc))

    now = utc_now_iso()
    record = {
        "voucher_id": bundle["voucher_id"],
        "holder_id": bundle["holder_id"],
        "amount_inr": bundle["amount_inr"],
        "spent_amount_inr": 0,
        "leaf_count": bundle["leaf_count"],
        "merkle_root": bundle["merkle_root"],
        "leaves_json": json.dumps(bundle["leaves"]),
        "status": "MINTED",
        "hop_count": 0,
        "blocked_replay_count": 0,
        "issuer_signature": bundle["issuer_signature"],
        "sandbox_mode": True,
        "created_at": now,
        "updated_at": now,
    }
    vouchers_table().put_item(Item=record)

    return json_response(
        201,
        {
            "voucher": bundle,
            "note": "All balances and ₹1 Merkle leaves are strictly SANDBOX / SIMULATED.",
        },
    )
