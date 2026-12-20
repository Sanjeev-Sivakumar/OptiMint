"""In-process end-to-end verification for OptiMint Phase 1 + Phase 2 backend.

Uses in-memory DynamoDB and SNS doubles supporting boto3 Attr filter
expressions, UpdateExpression atomic increments, and ConditionExpression replay checks.
"""

from __future__ import annotations

import copy
import json
import os
import re
import sys
import threading
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlparse

from boto3.dynamodb.conditions import And, AttributeBase, Equals
from botocore.exceptions import ClientError

_BACKEND_DIR = Path(__file__).resolve().parents[1]
_SRC_DIR = _BACKEND_DIR / "src"
_AGENT_DIR = _BACKEND_DIR / "agent"
_SCRIPTS_DIR = _BACKEND_DIR / "scripts"
for _p in (str(_BACKEND_DIR), str(_SRC_DIR), str(_AGENT_DIR), str(_SCRIPTS_DIR)):
    if _p not in sys.path:
        sys.path.insert(0, _p)

import budget_guard  # noqa: E402
import common  # noqa: E402
import crypto_vault  # noqa: E402
import verify_e2e_live  # noqa: E402
from handlers import bills, bills_create, mint, reconcile, state, sweep  # noqa: E402
from agent.liquidity_agent import (  # noqa: E402
    draft_elder_sweep_proposal,
    highlight_watch_due_bills,
    recommend_offline_mint_leaves,
    run_liquidity_assistant,
)


def _eval_condition(expr: Any, item: dict[str, Any]) -> bool:
    """Evaluate basic boto3 Attr().eq() and And() conditions for in-memory scans."""
    if expr is None:
        return True
    if isinstance(expr, Equals):
        attr, expected = expr._values
        attr_name = attr.name if isinstance(attr, AttributeBase) else str(attr)
        return item.get(attr_name) == expected
    if isinstance(expr, And):
        return all(_eval_condition(sub, item) for sub in expr._values)
    raise NotImplementedError(f"Unsupported filter expression in mock: {type(expr)}")


class MockDynamoTable:
    """Minimal DynamoDB table double supporting ConditionalCheckFailedException."""

    def __init__(self, table_name: str, key_name: str) -> None:
        self.table_name = table_name
        self.key_name = key_name
        self.items: dict[str, dict[str, Any]] = {}

    def put_item(
        self, *, Item: dict[str, Any], ConditionExpression: str | None = None
    ) -> dict[str, Any]:
        key_val = Item[self.key_name]
        if ConditionExpression == f"attribute_not_exists({self.key_name})":
            if key_val in self.items:
                raise ClientError(
                    {
                        "Error": {
                            "Code": "ConditionalCheckFailedException",
                            "Message": f"Duplicate key {key_val} in {self.table_name}",
                        }
                    },
                    "PutItem",
                )
        self.items[key_val] = copy.deepcopy(Item)
        return {"ResponseMetadata": {"HTTPStatusCode": 200}}

    def get_item(self, *, Key: dict[str, Any]) -> dict[str, Any]:
        key_val = Key[self.key_name]
        item = self.items.get(key_val)
        return {"Item": copy.deepcopy(item)} if item is not None else {}

    def update_item(
        self,
        *,
        Key: dict[str, Any],
        UpdateExpression: str,
        ExpressionAttributeValues: dict[str, Any],
        ExpressionAttributeNames: dict[str, str] | None = None,
    ) -> dict[str, Any]:
        key_val = Key[self.key_name]
        item = self.items.setdefault(key_val, {self.key_name: key_val})
        names = ExpressionAttributeNames or {}
        expr = UpdateExpression.strip()
        if expr.upper().startswith("SET "):
            expr = expr[4:]
        for clause in re.split(r",\s*(?![^()]*\))", expr):
            lhs, rhs = [part.strip() for part in clause.split("=", 1)]
            attr = names.get(lhs, lhs)
            if "if_not_exists(" in rhs and "+" in rhs:
                base_part, add_part = [p.strip() for p in rhs.split("+", 1)]
                inner = base_part[base_part.find("(") + 1 : base_part.rfind(")")]
                target_field, default_token = [x.strip() for x in inner.split(",", 1)]
                base_val = item.get(target_field, ExpressionAttributeValues[default_token])
                item[attr] = int(base_val) + int(ExpressionAttributeValues[add_part])
            else:
                item[attr] = copy.deepcopy(ExpressionAttributeValues[rhs])
        return {"Attributes": copy.deepcopy(item)}

    def scan(self, **kwargs: Any) -> dict[str, Any]:
        filt = kwargs.get("FilterExpression")
        matched = [
            copy.deepcopy(it) for it in self.items.values() if _eval_condition(filt, it)
        ]
        return {"Items": matched, "Count": len(matched)}


class MockDynamoResource:
    """In-memory DynamoDB resource holding the three OptiMint tables."""

    def __init__(self) -> None:
        self.tables = {
            "OptiMintVouchers": MockDynamoTable("OptiMintVouchers", "voucher_id"),
            "OptiMintSpentNonces": MockDynamoTable("OptiMintSpentNonces", "nonce_hash"),
            "OptiMintBillsAndSweeps": MockDynamoTable("OptiMintBillsAndSweeps", "item_id"),
        }

    def Table(self, name: str) -> MockDynamoTable:
        if name not in self.tables:
            raise KeyError(f"Unknown table: {name}")
        return self.tables[name]


class MockSNSClient:
    """In-memory SNS client recording all published alert messages."""

    def __init__(self) -> None:
        self.published: list[dict[str, Any]] = []

    def publish(self, *, TopicArn: str, Subject: str, Message: str) -> dict[str, Any]:
        msg_id = f"sns-{uuid.uuid4().hex[:12]}"
        self.published.append(
            {
                "MessageId": msg_id,
                "TopicArn": TopicArn,
                "Subject": Subject,
                "Message": json.loads(Message),
            }
        )
        return {"MessageId": msg_id}


def _invoke(
    handler_fn: Any, *, body: dict[str, Any] | None = None, query: dict[str, str] | None = None
) -> tuple[int, dict[str, Any]]:
    event: dict[str, Any] = {}
    if body is not None:
        event["body"] = json.dumps(body)
    if query is not None:
        event["queryStringParameters"] = query
    resp = handler_fn(event, None)
    return resp["statusCode"], json.loads(resp["body"])


def run_all_tests() -> None:
    ddb = MockDynamoResource()
    sns = MockSNSClient()
    common.configure_local_overrides(dynamodb_resource=ddb, sns_client=sns)

    holder_id = "elder-winter-001"
    print("1) Minting ₹500 sandbox voucher with zero static auto-seeded bills...")
    code, mint_data = _invoke(
        mint.lambda_handler, body={"holder_id": holder_id, "amount_inr": 500}
    )
    assert code == 201, f"Expected 201, got {code}: {mint_data}"
    assert "seeded_due_bills_count" not in mint_data
    voucher = mint_data["voucher"]
    assert voucher["amount_inr"] == 500
    assert voucher["leaf_count"] == 500
    assert len(voucher["leaves"]) == 500

    code, empty_bill_state = _invoke(state.lambda_handler, query={"holder_id": holder_id})
    assert code == 200
    assert empty_bill_state["due_bills"] == []

    print("2) Creating due bills dynamically via POST /bills/create...")
    code, bill1_data = _invoke(
        bills_create.lambda_handler,
        body={
            "holder_id": holder_id,
            "title": "Winter Grid Electricity",
            "amount_inr": 420,
            "due_date": "2026-12-22",
            "biller_tag": "ELECTRICITY",
        },
    )
    assert code == 201, f"Expected 201, got {code}: {bill1_data}"
    due_bill_id = bill1_data["bill"]["item_id"]
    assert bill1_data["bill"]["biller_tag"] == "ELECTRICITY"
    assert bill1_data["bill"]["status"] == "DUE"
    print(f"   PASS: Dynamic due bill created item_id={due_bill_id}")

    print("3) Reconciling ₹37 3-hop transfer (Commuter -> Bus Conductor -> Street Vendor) by final recipient...")
    hop_chain_3 = [holder_id, "Bus Conductor", "Street Vendor"]
    leaf_nonce_0 = voucher["leaves"][0]["nonce"]
    sig_37 = crypto_vault.sign_transfer(
        voucher_id=voucher["voucher_id"],
        nonce=leaf_nonce_0,
        hop_chain=hop_chain_3,
        amount_inr=37,
    )
    code, rec_data = _invoke(
        reconcile.lambda_handler,
        body={
            "holder_id": "Street Vendor",
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": leaf_nonce_0,
                    "hop_chain": hop_chain_3,
                    "amount_inr": 37,
                    "signature": sig_37,
                }
            ],
        },
    )
    assert code == 200, f"Expected 200, got {code}: {rec_data}"
    assert rec_data["accepted_count"] == 1
    assert rec_data["settled_inr"] == 37
    code, vendor_state = _invoke(state.lambda_handler, query={"holder_id": "Street Vendor"})
    assert code == 200 and vendor_state["received_multihop_inr"] == 37
    print("   PASS: Downstream 3-hop ₹37 transfer reconciled by Street Vendor.")

    print("4) Re-submitting exact spent nonce -> expecting HTTP 409 REPLAY_BLOCKED...")
    code, replay_data = _invoke(
        reconcile.lambda_handler,
        body={
            "holder_id": "Street Vendor",
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": leaf_nonce_0,
                    "hop_chain": hop_chain_3,
                    "amount_inr": 37,
                    "signature": sig_37,
                }
            ],
        },
    )
    assert code == 409, f"Expected 409, got {code}: {replay_data}"
    assert replay_data["replay_blocked_count"] == 1
    assert replay_data["results"][0]["status"] == "REPLAY_BLOCKED"
    print("   PASS: Replay blocked with HTTP 409 REPLAY_BLOCKED.")

    print("5) Rejecting 6-hop chain...")
    leaf_nonce_1 = voucher["leaves"][1]["nonce"]
    hop_chain_6 = ["Hop1", "Hop2", "Hop3", "Hop4", "Hop5", "Hop6"]
    sig_6 = crypto_vault.sign_payload(
        crypto_vault.transfer_signing_payload(
            voucher["voucher_id"], leaf_nonce_1, hop_chain_6, 10
        )
    )
    code, hop6_data = _invoke(
        reconcile.lambda_handler,
        body={
            "holder_id": holder_id,
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": leaf_nonce_1,
                    "hop_chain": hop_chain_6,
                    "amount_inr": 10,
                    "signature": sig_6,
                }
            ],
        },
    )
    assert code == 400, f"Expected 400, got {code}: {hop6_data}"
    assert hop6_data["results"][0]["code"] == "HOP_LIMIT_EXCEEDED"
    print("   PASS: 6-hop transfer rejected.")

    print("6) Inspecting live GET /state and paying dynamic due bill from WATCH channel...")
    code, state_before_bill = _invoke(state.lambda_handler, query={"holder_id": holder_id})
    assert code == 200
    assert state_before_bill["active_leaf_balance_inr"] == 463
    assert state_before_bill["blocked_replay_count"] == 1
    assert len(state_before_bill["due_bills"]) == 1

    code, bill_pay_data = _invoke(
        bills.lambda_handler,
        body={"item_id": due_bill_id, "holder_id": holder_id, "channel": "WATCH"},
    )
    assert code == 200, f"Expected 200, got {code}: {bill_pay_data}"
    assert bill_pay_data["bill"]["status"] == "PAID"
    assert bill_pay_data["bill"]["paid_channel"] == "WATCH"
    print("   PASS: Dynamic due bill paid via WATCH.")

    print("7) Verifying principal floor guard + ECDSA-signed sweep consent...")
    holder_priv, holder_pub_pem = crypto_vault.generate_holder_keypair()
    bad_sweep_payload = crypto_vault.consent_signing_payload(
        holder_id=holder_id,
        cached_balance_inr=14500,
        idle_days=9,
        protected_principal_floor=10000,
        proposed_sweep_inr=5000,
        liquidity_preference="T+0_INSTANT",
        payout_preference="QUARTERLY_SIMULATED",
    )
    bad_sig = crypto_vault.sign_payload(bad_sweep_payload, private_key=holder_priv)
    code, bad_sweep_resp = _invoke(
        sweep.lambda_handler,
        body={
            **bad_sweep_payload,
            "holder_public_key_pem": holder_pub_pem,
            "consent_signature": bad_sig,
        },
    )
    assert code == 400 and bad_sweep_resp["error"] == "PRINCIPAL_FLOOR_VIOLATION"

    good_sweep_payload = crypto_vault.consent_signing_payload(
        holder_id=holder_id,
        cached_balance_inr=14500,
        idle_days=9,
        protected_principal_floor=10000,
        proposed_sweep_inr=4500,
        liquidity_preference="T+0_INSTANT",
        payout_preference="QUARTERLY_SIMULATED",
    )
    good_sig = crypto_vault.sign_payload(good_sweep_payload, private_key=holder_priv)
    code, good_sweep_resp = _invoke(
        sweep.lambda_handler,
        body={
            **good_sweep_payload,
            "holder_public_key_pem": holder_pub_pem,
            "consent_signature": good_sig,
        },
    )
    assert code == 201 and good_sweep_resp["sweep"]["status"] == "SWEEP_EXECUTED_SIMULATED"
    print("   PASS: Principal floor protected and signed sweep accepted.")

    print("8) Verifying live-state Strands tools, HTTP API wiring, and provider config error...")
    # Start a local HTTP server backed by the 5 Lambda handlers to verify live HTTP tool calls + verify_e2e_live.py
    class _LocalApiHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _dispatch(self, method: str) -> None:
            parsed = urlparse(self.path)
            length = int(self.headers.get("Content-Length", "0"))
            raw_body = self.rfile.read(length).decode("utf-8") if length > 0 else ""
            query = {k: v[0] for k, v in parse_qs(parsed.query).items()}
            event = {"body": raw_body, "queryStringParameters": query}
            routes = {
                ("POST", "/mint"): mint.lambda_handler,
                ("POST", "/reconcile"): reconcile.lambda_handler,
                ("GET", "/state"): state.lambda_handler,
                ("POST", "/bills/create"): bills_create.lambda_handler,
                ("POST", "/bills/pay"): bills.lambda_handler,
                ("POST", "/sweep/consent"): sweep.lambda_handler,
            }
            fn = routes.get((method, parsed.path))
            if fn is None:
                self.send_response(404)
                self.end_headers()
                self.wfile.write(b'{"error":"NOT_FOUND"}')
                return
            resp = fn(event, None)
            self.send_response(resp["statusCode"])
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(resp["body"].encode("utf-8"))

        def do_GET(self) -> None:
            self._dispatch("GET")

        def do_POST(self) -> None:
            self._dispatch("POST")

    server = ThreadingHTTPServer(("127.0.0.1", 0), _LocalApiHandler)
    port = server.server_address[1]
    srv_thread = threading.Thread(target=server.serve_forever, daemon=True)
    srv_thread.start()
    try:
        local_url = f"http://127.0.0.1:{port}"
        os.environ["API_BASE_URL"] = local_url

        mint_rec = recommend_offline_mint_leaves(holder_id, route_days=2)
        assert mint_rec["current_active_leaves_inr"] == 463
        watch_cards = highlight_watch_due_bills(holder_id)
        assert watch_cards["due_count"] == 0
        sweep_prop = draft_elder_sweep_proposal(
            holder_id, idle_days=9, protected_principal_floor=400
        )
        assert sweep_prop["live_balance_inr"] == 463
        assert sweep_prop["proposed_sweep_inr"] == 63

        os.environ.pop("OLLAMA_MODEL", None)
        os.environ.pop("GROQ_API_KEY", None)
        os.environ.pop("GROQ_MODEL", None)
        llm_err = run_liquidity_assistant("Summarize my live sandbox state")
        assert llm_err["error"] == "AGENT_PROVIDER_NOT_CONFIGURED"

        live_report = verify_e2e_live.run_live_verification(local_url, adb_path=None)
        assert live_report["template_audit"]["zero_paid_resources_confirmed"] is True
        assert live_report["blocked_replay_count"] == 1
    finally:
        os.environ.pop("API_BASE_URL", None)
        server.shutdown()
        server.server_close()

    budget_res = budget_guard.ensure_monthly_budget()
    assert "ok" in budget_res

    for file_path in _BACKEND_DIR.rglob("*"):
        if file_path.is_file() and file_path.suffix in {".py", ".yaml", ".toml", ".md", ".txt"}:
            if file_path.name == "test_local.py":
                continue
            text = file_path.read_text(encoding="utf-8")
            assert "0% risk" not in text.lower(), f"Forbidden phrase in {file_path}"
            assert "android studio" not in text.lower(), f"Forbidden reference in {file_path}"

    print("   PASS: Live HTTP API tools, verify_e2e_live, budget guard, and compliance checks passed.")
    print("\nALL PHASE 1-3 BACKEND TESTS PASSED (SANDBOX / SIMULATED, ZERO AWS CHARGES).")


if __name__ == "__main__":
    run_all_tests()
