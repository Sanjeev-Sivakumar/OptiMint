"""Lambda handler for GET /state?holder_id=... (SANDBOX / SIMULATED)."""

from __future__ import annotations

from typing import Any

from boto3.dynamodb.conditions import Attr

from common import (
    DEFAULT_PROTECTED_FLOOR_INR,
    SWEEP_INSTRUMENT_LABEL,
    bills_sweeps_table,
    error_response,
    json_response,
    scan_all,
    spent_nonces_table,
    vouchers_table,
)


def get_holder_state_data(holder_id: str) -> dict[str, Any]:
    """Dynamically aggregate voucher balances, spent nonces, due bills, and sweeps."""
    vouchers = scan_all(vouchers_table(), filter_expression=Attr("holder_id").eq(holder_id))
    voucher_ids = {v["voucher_id"] for v in vouchers}

    all_nonces = scan_all(spent_nonces_table())
    spent_nonces = [
        n
        for n in all_nonces
        if n.get("holder_id") == holder_id or n.get("voucher_id") in voucher_ids
    ]

    bills_and_sweeps = scan_all(
        bills_sweeps_table(), filter_expression=Attr("holder_id").eq(holder_id)
    )

    spent_by_voucher: dict[str, int] = {}
    for entry in spent_nonces:
        vid = entry.get("voucher_id", "")
        spent_by_voucher[vid] = spent_by_voucher.get(vid, 0) + int(
            entry.get("amount_inr", 0)
        )

    minted_total_inr = sum(int(v.get("amount_inr", 0)) for v in vouchers)
    spent_from_own_vouchers = sum(
        int(n.get("amount_inr", 0))
        for n in spent_nonces
        if n.get("voucher_id") in voucher_ids
    )
    received_multihop_inr = sum(
        int(n.get("amount_inr", 0))
        for n in spent_nonces
        if n.get("voucher_id") not in voucher_ids and n.get("holder_id") == holder_id
    )
    spent_total_inr = spent_from_own_vouchers
    active_leaf_balance_inr = max(0, minted_total_inr - spent_from_own_vouchers) + received_multihop_inr
    blocked_replay_count = sum(int(v.get("blocked_replay_count", 0)) for v in vouchers)

    voucher_summaries = [
        {
            "voucher_id": v["voucher_id"],
            "amount_inr": int(v.get("amount_inr", 0)),
            "leaf_count": int(v.get("leaf_count", 0)),
            "spent_amount_inr": spent_by_voucher.get(
                v["voucher_id"], int(v.get("spent_amount_inr", 0))
            ),
            "remaining_leaf_balance_inr": max(
                0,
                int(v.get("amount_inr", 0))
                - spent_by_voucher.get(v["voucher_id"], int(v.get("spent_amount_inr", 0))),
            ),
            "merkle_root": v.get("merkle_root"),
            "status": v.get("status", "MINTED"),
            "hop_count": int(v.get("hop_count", 0)),
            "blocked_replay_count": int(v.get("blocked_replay_count", 0)),
        }
        for v in vouchers
    ]

    due_bills_raw = [b for b in bills_and_sweeps if b.get("kind") == "DUE_BILL"]
    due_bills = [
        {
            "item_id": b["item_id"],
            "title": b.get("title"),
            "biller_tag": b.get("biller_tag", "GENERAL"),
            "amount_inr": int(b.get("amount_inr", 0)),
            "due_date": b.get("due_date"),
            "status": b.get("status"),
            "paid_channel": b.get("paid_channel"),
            "watch_notified": bool(b.get("watch_notified", False)),
            "updated_at": b.get("updated_at"),
            "dashboard": {
                "title": b.get("title"),
                "amount_inr": int(b.get("amount_inr", 0)),
                "due_date": b.get("due_date"),
                "status": b.get("status"),
                "sandbox_label": "SANDBOX / SIMULATED",
            },
            "watch": {
                "short_title": str(b.get("title", "Bill")).split(" (")[0][:24],
                "amount_inr": int(b.get("amount_inr", 0)),
                "due_date": b.get("due_date"),
                "status": b.get("status"),
                "tap_to_pay": b.get("status") == "DUE",
            },
        }
        for b in due_bills_raw
    ]

    sweeps_raw = sorted(
        [s for s in bills_and_sweeps if s.get("kind") == "IDLE_SWEEP"],
        key=lambda item: str(item.get("updated_at", "")),
    )
    if sweeps_raw:
        protected_floor = int(
            sweeps_raw[-1].get("protected_principal_floor", DEFAULT_PROTECTED_FLOOR_INR)
        )
    elif due_bills_raw:
        protected_floor = int(
            due_bills_raw[0].get("protected_principal_floor", DEFAULT_PROTECTED_FLOOR_INR)
        )
    else:
        protected_floor = DEFAULT_PROTECTED_FLOOR_INR

    executed_sweeps = [
        s for s in sweeps_raw if s.get("status") == "SWEEP_EXECUTED_SIMULATED"
    ]
    total_swept_inr = sum(int(s.get("amount_inr", 0)) for s in executed_sweeps)

    return {
        "holder_id": holder_id,
        "sandbox_mode": True,
        "sandbox_label": "SANDBOX / SIMULATED",
        "active_leaf_balance_inr": active_leaf_balance_inr,
        "minted_total_inr": minted_total_inr,
        "spent_total_inr": spent_total_inr,
        "received_multihop_inr": received_multihop_inr,
        "blocked_replay_count": blocked_replay_count,
        "vouchers": voucher_summaries,
        "spent_nonces": [
            {
                "nonce_hash": n["nonce_hash"],
                "voucher_id": n.get("voucher_id"),
                "amount_inr": int(n.get("amount_inr", 0)),
                "hop_chain": n.get("hop_chain", []),
                "hop_count": len(n.get("hop_chain", [])),
                "settled_at": n.get("settled_at"),
            }
            for n in spent_nonces
        ],
        "due_bills": due_bills,
        "protected_principal_floor": protected_floor,
        "simulated_sweep_bucket": {
            "instrument": SWEEP_INSTRUMENT_LABEL,
            "total_swept_inr": total_swept_inr,
            "protected_principal_floor_inr": protected_floor,
            "sweep_count": len(sweeps_raw),
            "records": sweeps_raw,
        },
    }


def lambda_handler(event: dict[str, Any], context: Any = None) -> dict[str, Any]:
    """Return dynamic sandbox state for the requested holder_id."""
    params = event.get("queryStringParameters") or {}
    holder_id = (params.get("holder_id") or "").strip()
    if not holder_id:
        return error_response(
            400, "MISSING_HOLDER_ID", "Query parameter holder_id is required"
        )
    return json_response(200, get_holder_state_data(holder_id))
