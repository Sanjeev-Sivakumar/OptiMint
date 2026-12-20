"""Shared AWS resource accessors, HTTP helpers, and sandbox fixtures for OptiMint."""

from __future__ import annotations

import base64
import json
import os
from datetime import datetime, timezone
from decimal import Decimal
from typing import Any

import boto3

from crypto_vault import SANDBOX_LABEL

DEFAULT_PROTECTED_FLOOR_INR = 0
SWEEP_INSTRUMENT_LABEL = "SANDBOX / SIMULATED sovereign-backed capital-preservation sweep"

# Optional in-process resource overrides for local test harness
_OVERRIDES: dict[str, Any] = {}


def configure_local_overrides(
    *,
    dynamodb_resource: Any = None,
    sns_client: Any = None,
) -> None:
    """Register in-process DynamoDB/SNS doubles for zero-cost local testing."""
    _OVERRIDES.clear()
    if dynamodb_resource is not None:
        _OVERRIDES["dynamodb"] = dynamodb_resource
    if sns_client is not None:
        _OVERRIDES["sns"] = sns_client


def clear_local_overrides() -> None:
    """Clear any injected local test doubles."""
    _OVERRIDES.clear()


def get_dynamodb_resource() -> Any:
    """Return injected or boto3 DynamoDB resource."""
    if "dynamodb" in _OVERRIDES:
        return _OVERRIDES["dynamodb"]
    return boto3.resource("dynamodb")


def get_sns_client() -> Any:
    """Return injected or boto3 SNS client."""
    if "sns" in _OVERRIDES:
        return _OVERRIDES["sns"]
    return boto3.client("sns")


def get_table(env_name: str, default_name: str) -> Any:
    """Look up a DynamoDB Table object by environment variable or default name."""
    table_name = os.environ.get(env_name, default_name)
    return get_dynamodb_resource().Table(table_name)


def vouchers_table() -> Any:
    return get_table("VOUCHERS_TABLE", "OptiMintVouchers")


def spent_nonces_table() -> Any:
    return get_table("SPENT_NONCES_TABLE", "OptiMintSpentNonces")


def bills_sweeps_table() -> Any:
    return get_table("BILLS_SWEEPS_TABLE", "OptiMintBillsAndSweeps")


def utc_now_iso() -> str:
    """Return current UTC timestamp in ISO-8601 format."""
    return datetime.now(timezone.utc).isoformat()


def to_python(value: Any) -> Any:
    """Recursively convert DynamoDB Decimals to int/float for JSON serialization."""
    if isinstance(value, Decimal):
        return int(value) if value % 1 == 0 else float(value)
    if isinstance(value, list):
        return [to_python(item) for item in value]
    if isinstance(value, dict):
        return {k: to_python(v) for k, v in value.items()}
    return value


def parse_json_body(event: dict[str, Any]) -> dict[str, Any]:
    """Parse JSON request body from an API Gateway HTTP API event."""
    raw = event.get("body")
    if raw is None or raw == "":
        return {}
    if isinstance(raw, dict):
        return raw
    if event.get("isBase64Encoded"):
        raw = base64.b64decode(raw).decode("utf-8")
    parsed = json.loads(raw)
    if not isinstance(parsed, dict):
        raise ValueError("JSON request body must be an object")
    return parsed


def json_response(status_code: int, payload: dict[str, Any]) -> dict[str, Any]:
    """Build a CORS-enabled API Gateway HTTP API v2 JSON response."""
    enriched = {
        "sandbox_mode": True,
        "sandbox_label": SANDBOX_LABEL,
        **to_python(payload),
    }
    return {
        "statusCode": status_code,
        "headers": {
            "Content-Type": "application/json",
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Headers": "Content-Type,Authorization,X-Amz-Date,X-Api-Key",
            "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
            "X-OptiMint-Environment": SANDBOX_LABEL,
        },
        "body": json.dumps(enriched),
    }


def error_response(
    status_code: int, error_code: str, message: str, extra: dict[str, Any] | None = None
) -> dict[str, Any]:
    """Return a structured error JSON response."""
    body: dict[str, Any] = {"error": error_code, "message": message}
    if extra:
        body.update(extra)
    return json_response(status_code, body)


def scan_all(table: Any, filter_expression: Any = None) -> list[dict[str, Any]]:
    """Scan all pages of a DynamoDB table with optional filter expression."""
    items: list[dict[str, Any]] = []
    kwargs: dict[str, Any] = {}
    if filter_expression is not None:
        kwargs["FilterExpression"] = filter_expression

    while True:
        resp = table.scan(**kwargs)
        items.extend(resp.get("Items", []))
        last_key = resp.get("LastEvaluatedKey")
        if not last_key:
            break
        kwargs["ExclusiveStartKey"] = last_key
    return [to_python(item) for item in items]


def publish_alert(subject: str, message_payload: dict[str, Any]) -> dict[str, Any]:
    """Publish a sandbox alert or summary to OptiMintAlertsTopic."""
    topic_arn = os.environ.get(
        "ALERTS_TOPIC_ARN", "arn:aws:sns:ap-south-1:000000000000:OptiMintAlertsTopic"
    )
    body = {
        "sandbox_mode": True,
        "sandbox_label": SANDBOX_LABEL,
        **to_python(message_payload),
    }
    resp = get_sns_client().publish(
        TopicArn=topic_arn,
        Subject=subject[:100],
        Message=json.dumps(body),
    )
    return {"topic_arn": topic_arn, "message_id": resp.get("MessageId")}


def require_non_empty_str(data: dict[str, Any], field: str) -> str:
    """Validate and return a stripped non-empty string field."""
    val = data.get(field)
    if not isinstance(val, str) or not val.strip():
        raise ValueError(f"{field} must be a non-empty string")
    return val.strip()


def require_int(
    data: dict[str, Any], field: str, *, min_val: int = 0, max_val: int | None = None
) -> int:
    """Validate and return an integer field within [min_val, max_val]."""
    val = data.get(field)
    if isinstance(val, bool) or not isinstance(val, int):
        raise ValueError(f"{field} must be an integer")
    if val < min_val:
        raise ValueError(f"{field} must be >= {min_val}")
    if max_val is not None and val > max_val:
        raise ValueError(f"{field} must be <= {max_val}")
    return val
