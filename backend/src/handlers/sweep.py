"""Lambda handler for POST /sweep/consent (SANDBOX / SIMULATED)."""

from __future__ import annotations

import json
import uuid
from typing import Any

from common import (
    SWEEP_INSTRUMENT_LABEL,
    bills_sweeps_table,
    error_response,
    json_response,
    parse_json_body,
    publish_alert,
    require_int,
    require_non_empty_str,
    utc_now_iso,
)
from crypto_vault import consent_signing_payload, verify_signature


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Verify principal floor and ECDSA consent before staging/executing simulated sweep."""
    try:
        body = parse_json_body(event)
        holder_id = require_non_empty_str(body, "holder_id")
        cached_balance_inr = require_int(body, "cached_balance_inr", min_val=0)
        idle_days = require_int(body, "idle_days", min_val=0)
        protected_principal_floor = require_int(
            body, "protected_principal_floor", min_val=0
        )
        proposed_sweep_inr = require_int(body, "proposed_sweep_inr", min_val=1)
        liquidity_preference = require_non_empty_str(body, "liquidity_preference")
        payout_preference = require_non_empty_str(body, "payout_preference")
        holder_public_key_pem = require_non_empty_str(body, "holder_public_key_pem")
        consent_signature = require_non_empty_str(body, "consent_signature")
    except (ValueError, json.JSONDecodeError) as exc:
        return error_response(400, "INVALID_SWEEP_REQUEST", str(exc))

    max_sweepable_inr = max(0, cached_balance_inr - protected_principal_floor)
    if proposed_sweep_inr > max_sweepable_inr:
        return error_response(
            400,
            "PRINCIPAL_FLOOR_VIOLATION",
            (
                f"Proposed sweep {proposed_sweep_inr} INR exceeds sweepable surplus "
                f"{max_sweepable_inr} INR above protected principal floor "
                f"{protected_principal_floor} INR"
            ),
            {
                "max_sweepable_inr": max_sweepable_inr,
                "protected_principal_floor": protected_principal_floor,
            },
        )

    payload_to_verify = consent_signing_payload(
        holder_id=holder_id,
        cached_balance_inr=cached_balance_inr,
        idle_days=idle_days,
        protected_principal_floor=protected_principal_floor,
        proposed_sweep_inr=proposed_sweep_inr,
        liquidity_preference=liquidity_preference,
        payout_preference=payout_preference,
    )
    if not verify_signature(
        payload_to_verify, consent_signature, public_key_pem=holder_public_key_pem
    ):
        return error_response(
            400,
            "INVALID_CONSENT_SIGNATURE",
            "Holder ECDSA P-256 consent signature verification failed",
        )

    now = utc_now_iso()
    item_id = f"sweep-{uuid.uuid4().hex[:16]}"
    record = {
        "item_id": item_id,
        "holder_id": holder_id,
        "kind": "IDLE_SWEEP",
        "title": SWEEP_INSTRUMENT_LABEL,
        "amount_inr": proposed_sweep_inr,
        "cached_balance_inr": cached_balance_inr,
        "idle_days": idle_days,
        "due_date": "",
        "protected_principal_floor": protected_principal_floor,
        "liquidity_preference": liquidity_preference,
        "payout_preference": payout_preference,
        "status": "SWEEP_EXECUTED_SIMULATED",
        "consent_signature": consent_signature,
        "watch_notified": True,
        "sandbox_mode": True,
        "updated_at": now,
    }
    bills_sweeps_table().put_item(Item=record)

    alert = publish_alert(
        "OptiMint Sandbox Idle Sweep Executed",
        {
            "event": "SWEEP_EXECUTED_SIMULATED",
            "item_id": item_id,
            "holder_id": holder_id,
            "proposed_sweep_inr": proposed_sweep_inr,
            "protected_principal_floor": protected_principal_floor,
            "instrument": SWEEP_INSTRUMENT_LABEL,
        },
    )

    return json_response(
        201,
        {
            "sweep": record,
            "instrument_label": SWEEP_INSTRUMENT_LABEL,
            "sns_alert": alert,
        },
    )
