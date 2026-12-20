"""Strands Agents Liquidity & Bill Assistant for OptiMint (SANDBOX / SIMULATED).

Uses the open-source `strands-agents` SDK wired to free, open model providers
configured strictly via environment variables:
  1. Default: local Ollama endpoint (OLLAMA_HOST, default http://localhost:11434,
     and OLLAMA_MODEL) requiring zero API keys and spending zero AWS credits.
  2. Optional free-tier OpenAI-compatible provider: GROQ_API_KEY + GROQ_MODEL
     (optional GROQ_BASE_URL, default https://api.groq.com/openai/v1).

Every tool calls the live API_BASE_URL endpoints (GET /state, POST /bills/create,
POST /bills/pay, POST /sweep/consent) so all recommendations come from live
DynamoDB records. Never returns canned fallback responses.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

from strands import Agent, tool

_SRC_DIR = str(Path(__file__).resolve().parents[1] / "src")
if _SRC_DIR not in sys.path:
    sys.path.insert(0, _SRC_DIR)

import common  # noqa: E402
from common import DEFAULT_PROTECTED_FLOOR_INR, SWEEP_INSTRUMENT_LABEL  # noqa: E402
from handlers.state import get_holder_state_data  # noqa: E402

SYSTEM_PROMPT = (
    "You are the OptiMint Sandbox Liquidity and Bill Assistant. "
    "All balances, yields, and bill settlements are strictly SANDBOX / SIMULATED. "
    "Never claim risk-free returns. Always invoke the live API tools to inspect "
    "real DynamoDB state, describe sweeps as "
    f"'{SWEEP_INSTRUMENT_LABEL}', protect the elder principal floor, and require "
    "explicit holder biometric consent before moving any simulated funds."
)


_CACHED_CFN_API_URL: str | None = None


def _resolve_api_base_url() -> str:
    global _CACHED_CFN_API_URL
    env_url = (
        os.environ.get("API_BASE_URL")
        or os.environ.get("OPTIMINT_API_BASE_URL")
        or ""
    ).strip().rstrip("/")
    if env_url:
        return env_url
    if _CACHED_CFN_API_URL is not None:
        return _CACHED_CFN_API_URL
    try:
        import boto3

        stack_name = os.environ.get("OPTIMINT_STACK_NAME", "optimint-backend").strip()
        region = os.environ.get("AWS_REGION") or os.environ.get("AWS_DEFAULT_REGION") or "ap-south-1"
        cfn = boto3.client("cloudformation", region_name=region)
        resp = cfn.describe_stacks(StackName=stack_name)
        outputs = resp.get("Stacks", [{}])[0].get("Outputs", [])
        api_out = next((o["OutputValue"] for o in outputs if o.get("OutputKey") == "ApiEndpoint"), "")
        _CACHED_CFN_API_URL = api_out.strip().rstrip("/")
    except Exception:
        _CACHED_CFN_API_URL = ""
    return _CACHED_CFN_API_URL


def _http_json(method: str, path: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
    api_base = _resolve_api_base_url()
    if not api_base:
        raise RuntimeError(
            "API_BASE_URL is not configured. Set API_BASE_URL to your deployed HTTP API endpoint."
        )
    url = f"{api_base}{path}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {"Content-Type": "application/json"} if payload is not None else {}
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        err_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"{method} {path} failed ({exc.code}): {err_body}") from exc


def _fetch_live_holder_state(holder_id: str) -> dict[str, Any]:
    """Fetch live holder state from API_BASE_URL, or injected local test tables."""
    if _resolve_api_base_url():
        query = urllib.parse.urlencode({"holder_id": holder_id})
        return _http_json("GET", f"/state?{query}")
    if common._OVERRIDES:  # In-process unit test tables only
        return get_holder_state_data(holder_id)
    raise RuntimeError(
        "API_BASE_URL is not configured. Set API_BASE_URL to inspect live DynamoDB state."
    )


@tool
def inspect_holder_state(holder_id: str) -> dict[str, Any]:
    """Call GET /state?holder_id=... to inspect live SANDBOX / SIMULATED state."""
    return _fetch_live_holder_state(holder_id)


@tool
def create_due_bill_live(
    holder_id: str,
    title: str,
    amount_inr: int,
    due_date: str,
    biller_tag: str = "GENERAL",
) -> dict[str, Any]:
    """Call POST /bills/create to persist a new simulated due bill in DynamoDB."""
    return _http_json(
        "POST",
        "/bills/create",
        {
            "holder_id": holder_id,
            "title": title,
            "amount_inr": int(amount_inr),
            "due_date": due_date,
            "biller_tag": biller_tag,
        },
    )


@tool
def pay_due_bill_live(
    item_id: str,
    holder_id: str,
    channel: str = "WATCH",
    nonce: str | None = None,
) -> dict[str, Any]:
    """Call POST /bills/pay to settle a due bill and publish SNS alert."""
    body: dict[str, Any] = {
        "item_id": item_id,
        "holder_id": holder_id,
        "channel": channel,
    }
    if nonce:
        body["nonce"] = nonce
    return _http_json("POST", "/bills/pay", body)


@tool
def submit_sweep_consent_live(
    holder_id: str,
    cached_balance_inr: int,
    idle_days: int,
    protected_principal_floor: int,
    proposed_sweep_inr: int,
    liquidity_preference: str,
    payout_preference: str,
    holder_public_key_pem: str,
    consent_signature: str,
) -> dict[str, Any]:
    """Call POST /sweep/consent with holder-signed ECDSA consent payload."""
    return _http_json(
        "POST",
        "/sweep/consent",
        {
            "holder_id": holder_id,
            "cached_balance_inr": int(cached_balance_inr),
            "idle_days": int(idle_days),
            "protected_principal_floor": int(protected_principal_floor),
            "proposed_sweep_inr": int(proposed_sweep_inr),
            "liquidity_preference": liquidity_preference,
            "payout_preference": payout_preference,
            "holder_public_key_pem": holder_public_key_pem,
            "consent_signature": consent_signature,
        },
    )


@tool
def recommend_offline_mint_leaves(
    holder_id: str,
    route_days: int = 2,
    daily_transit_inr: int = 120,
    buffer_inr: int = 100,
) -> dict[str, Any]:
    """Recommend how many atomic ₹1 leaves to pre-mint from live GET /state records."""
    state = _fetch_live_holder_state(holder_id)
    current_leaves = int(state.get("active_leaf_balance_inr", 0))
    due_total = sum(
        int(b.get("amount_inr", 0))
        for b in state.get("due_bills", [])
        if b.get("status") == "DUE"
    )
    target_leaves = max(1, route_days * daily_transit_inr + buffer_inr + due_total)
    recommended_mint = max(0, target_leaves - current_leaves)
    return {
        "sandbox_mode": True,
        "sandbox_label": "SANDBOX / SIMULATED",
        "holder_id": holder_id,
        "current_active_leaves_inr": current_leaves,
        "live_due_bills_total_inr": due_total,
        "target_winter_route_leaves_inr": target_leaves,
        "recommended_pre_mint_inr": recommended_mint,
        "max_offline_hops": 5,
    }


@tool
def highlight_watch_due_bills(holder_id: str) -> dict[str, Any]:
    """Format upcoming live due bills from GET /state for watch display."""
    state = _fetch_live_holder_state(holder_id)
    upcoming = [
        {
            "item_id": b["item_id"],
            "biller_tag": b.get("biller_tag", "GENERAL"),
            **b["watch"],
            "sandbox_label": "SANDBOX / SIMULATED",
        }
        for b in state.get("due_bills", [])
        if b.get("status") == "DUE"
    ]
    return {
        "sandbox_mode": True,
        "sandbox_label": "SANDBOX / SIMULATED",
        "holder_id": holder_id,
        "due_count": len(upcoming),
        "watch_cards": upcoming,
    }


@tool
def draft_elder_sweep_proposal(
    holder_id: str,
    idle_days: int,
    protected_principal_floor: int | None = None,
    liquidity_preference: str = "T+0_INSTANT",
    payout_preference: str = "QUARTERLY_SIMULATED",
) -> dict[str, Any]:
    """Draft a sovereign-backed capital-preservation allocation proposal from live state."""
    state = _fetch_live_holder_state(holder_id)
    live_balance_inr = int(state.get("active_leaf_balance_inr", 0))
    floor_inr = (
        int(protected_principal_floor)
        if protected_principal_floor is not None
        else int(state.get("protected_principal_floor", DEFAULT_PROTECTED_FLOOR_INR))
    )
    sweepable = max(0, live_balance_inr - floor_inr)
    return {
        "sandbox_mode": True,
        "sandbox_label": "SANDBOX / SIMULATED",
        "holder_id": holder_id,
        "eligible": sweepable > 0 and int(idle_days) >= 3,
        "live_balance_inr": live_balance_inr,
        "idle_days": int(idle_days),
        "protected_principal_floor": floor_inr,
        "proposed_sweep_inr": sweepable,
        "liquidity_preference": liquidity_preference,
        "payout_preference": payout_preference,
        "instrument": SWEEP_INSTRUMENT_LABEL,
        "requires_biometric_consent": True,
        "consent_status": (
            "WAITING_FOR_HOLDER_BIOMETRIC_CONSENT"
            if sweepable > 0 and int(idle_days) >= 3
            else "NO_ELIGIBLE_SURPLUS_ABOVE_FLOOR"
        ),
    }


TOOLS = [
    inspect_holder_state,
    create_due_bill_live,
    pay_due_bill_live,
    submit_sweep_consent_live,
    recommend_offline_mint_leaves,
    highlight_watch_due_bills,
    draft_elder_sweep_proposal,
]


def _check_ollama_reachable(host: str) -> tuple[bool, str]:
    url = f"{host.rstrip('/')}/api/tags"
    try:
        with urllib.request.urlopen(url, timeout=2.5) as resp:
            return resp.status == 200, ""
    except Exception as exc:
        return False, str(exc)


def resolve_model_provider() -> tuple[Any | None, dict[str, Any] | None]:
    """Resolve free Strands model provider from env vars (Groq OpenAI-compatible or local Ollama)."""
    groq_key = os.environ.get("GROQ_API_KEY", "").strip()
    groq_model = os.environ.get("GROQ_MODEL", "").strip()
    groq_base_url = os.environ.get("GROQ_BASE_URL", "https://api.groq.com/openai/v1").strip()

    if groq_key or groq_model:
        missing = []
        if not groq_key:
            missing.append("GROQ_API_KEY")
        if not groq_model:
            missing.append("GROQ_MODEL")
        if missing:
            return None, {
                "http_status": 400,
                "error": "GROQ_CONFIG_INCOMPLETE",
                "missing_env_vars": missing,
                "message": (
                    "Both GROQ_API_KEY and GROQ_MODEL must be set to use the free-tier "
                    "OpenAI-compatible Groq provider."
                ),
            }
        try:
            from strands.models.openai import OpenAIModel
        except ImportError as exc:
            return None, {
                "http_status": 500,
                "error": "MISSING_OPENAI_PACKAGE",
                "message": f"Install strands-agents[openai] / openai package: {exc}",
            }
        return (
            OpenAIModel(
                client_args={"api_key": groq_key, "base_url": groq_base_url},
                model_id=groq_model,
            ),
            None,
        )

    # Default: local Ollama endpoint (zero API keys, zero AWS credits)
    ollama_host = os.environ.get("OLLAMA_HOST", "http://localhost:11434").strip()
    ollama_model = os.environ.get("OLLAMA_MODEL", "").strip()
    if not ollama_model:
        return None, {
            "http_status": 503,
            "error": "AGENT_PROVIDER_NOT_CONFIGURED",
            "missing_env_vars": ["OLLAMA_MODEL"],
            "checked_ollama_host": ollama_host,
            "message": (
                "No free Strands model provider configured. Set OLLAMA_MODEL (with local "
                f"Ollama running at OLLAMA_HOST={ollama_host}) or set GROQ_API_KEY and GROQ_MODEL."
            ),
        }

    reachable, detail = _check_ollama_reachable(ollama_host)
    if not reachable:
        return None, {
            "http_status": 503,
            "error": "OLLAMA_UNREACHABLE",
            "checked_ollama_host": ollama_host,
            "ollama_model": ollama_model,
            "message": (
                f"Local Ollama service is not reachable at {ollama_host} ({detail}). "
                "Start Ollama locally or set GROQ_API_KEY and GROQ_MODEL."
            ),
        }

    try:
        from strands.models.ollama import OllamaModel
    except ImportError as exc:
        return None, {
            "http_status": 500,
            "error": "MISSING_OLLAMA_PACKAGE",
            "message": f"Install strands-agents[ollama] / ollama package: {exc}",
        }

    return OllamaModel(host=ollama_host, model_id=ollama_model), None


def build_strands_agent() -> Agent:
    """Construct a Strands Agent using the configured free Ollama or Groq provider."""
    model, err = resolve_model_provider()
    if err is not None or model is None:
        raise RuntimeError(json.dumps(err))
    return Agent(model=model, tools=TOOLS, system_prompt=SYSTEM_PROMPT)


def run_liquidity_assistant(prompt: str) -> dict[str, Any]:
    """Run live Strands Agent query; returns structured config error if provider missing."""
    if not isinstance(prompt, str) or not prompt.strip():
        return {
            "http_status": 400,
            "sandbox_mode": True,
            "sandbox_label": "SANDBOX / SIMULATED",
            "error": "INVALID_PROMPT",
            "message": "Prompt must be a non-empty string.",
        }

    if not _resolve_api_base_url() and not common._OVERRIDES:
        return {
            "http_status": 400,
            "sandbox_mode": True,
            "sandbox_label": "SANDBOX / SIMULATED",
            "error": "API_BASE_URL_NOT_CONFIGURED",
            "missing_env_vars": ["API_BASE_URL"],
            "message": "Set API_BASE_URL to your deployed HttpApi endpoint before invoking agent tools.",
        }

    model, err = resolve_model_provider()
    if err is not None or model is None:
        return {
            "sandbox_mode": True,
            "sandbox_label": "SANDBOX / SIMULATED",
            **(err or {"http_status": 503, "error": "AGENT_PROVIDER_NOT_CONFIGURED"}),
        }

    agent = Agent(model=model, tools=TOOLS, system_prompt=SYSTEM_PROMPT)
    response = agent(prompt)
    return {
        "http_status": 200,
        "provider": type(model).__name__,
        "sandbox_mode": True,
        "sandbox_label": "SANDBOX / SIMULATED",
        "response_text": str(response),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="OptiMint Strands Agent CLI (SANDBOX / SIMULATED)")
    parser.add_argument("--prompt", required=True, help="Natural language liquidity/bill prompt")
    args = parser.parse_args()
    result = run_liquidity_assistant(args.prompt)
    print(json.dumps(result, indent=2))
    return 0 if result.get("http_status") == 200 else 1


if __name__ == "__main__":
    raise SystemExit(main())
