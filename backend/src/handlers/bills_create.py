"""Lambda handler for POST /bills/create (SANDBOX / SIMULATED)."""

from __future__ import annotations

import json
import uuid
from typing import Any

from common import (
    DEFAULT_PROTECTED_FLOOR_INR,
    bills_sweeps_table,
    error_response,
    json_response,
    parse_json_body,
    publish_alert,
    require_int,
    require_non_empty_str,
    utc_now_iso,
)


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Create a dynamic simulated due bill for a holder in OptiMintBillsAndSweeps."""
    try:
        body = parse_json_body(event)
        holder_id = require_non_empty_str(body, "holder_id")
        title = require_non_empty_str(body, "title")
        amount_inr = require_int(body, "amount_inr", min_val=1, max_val=500000)
        due_date = require_non_empty_str(body, "due_date")
        biller_tag = require_non_empty_str(body, "biller_tag")
    except (ValueError, json.JSONDecodeError) as exc:
        return error_response(400, "INVALID_BILL_CREATE_REQUEST", str(exc))

    now = utc_now_iso()
    item_id = f"bill-{uuid.uuid4().hex[:16]}"
    record = {
        "item_id": item_id,
        "holder_id": holder_id,
        "kind": "DUE_BILL",
        "title": title,
        "biller_tag": biller_tag,
        "amount_inr": amount_inr,
        "due_date": due_date,
        "protected_principal_floor": DEFAULT_PROTECTED_FLOOR_INR,
        "liquidity_preference": "T+0_INSTANT",
        "payout_preference": "AUTO_ALERT",
        "status": "DUE",
        "consent_signature": "",
        "watch_notified": True,
        "sandbox_mode": True,
        "updated_at": now,
    }
    bills_sweeps_table().put_item(Item=record)

    alert = publish_alert(
        "OptiMint Sandbox Due Bill Created",
        {
            "event": "BILL_CREATED",
            "item_id": item_id,
            "holder_id": holder_id,
            "title": title,
            "biller_tag": biller_tag,
            "amount_inr": amount_inr,
            "due_date": due_date,
        },
    )

    return json_response(
        201,
        {
            "bill": record,
            "sns_alert": alert,
        },
    )
