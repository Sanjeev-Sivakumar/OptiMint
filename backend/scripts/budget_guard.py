"""Create or verify a $1.00 USD monthly AWS Budget alert for OptiMint.

Uses boto3 `budgets` and `sts` with graceful handling when AWS credentials or
IAM budget permissions are missing. Never creates any paid AWS resources.
"""

from __future__ import annotations

import argparse
import json
import sys
from typing import Any

import boto3
from botocore.exceptions import BotoCoreError, ClientError, NoCredentialsError, PartialCredentialsError


def ensure_monthly_budget(
    *,
    budget_name: str = "OptiMint-ZeroCost-Guard-1USD",
    limit_usd: str = "1.0",
    alert_email: str | None = None,
) -> dict[str, Any]:
    """Create or verify a $1.00 USD monthly AWS Budget with actual & forecasted alerts."""
    try:
        sts = boto3.client("sts")
        account_id = sts.get_caller_identity()["Account"]
    except (NoCredentialsError, PartialCredentialsError) as exc:
        return {
            "ok": False,
            "error": "AWS_CREDENTIALS_NOT_CONFIGURED",
            "message": f"AWS credentials not found: {exc}. Run `aws configure` or export AWS_ACCESS_KEY_ID/AWS_SECRET_ACCESS_KEY.",
        }
    except (ClientError, BotoCoreError) as exc:
        return {
            "ok": False,
            "error": "AWS_STS_ERROR",
            "message": str(exc),
        }

    budgets = boto3.client("budgets")
    try:
        existing = budgets.describe_budget(AccountId=account_id, BudgetName=budget_name)
        budget = existing["Budget"]
        return {
            "ok": True,
            "status": "ALREADY_EXISTS",
            "account_id": account_id,
            "budget_name": budget_name,
            "limit_usd": budget["BudgetLimit"]["Amount"],
            "time_unit": budget["TimeUnit"],
        }
    except ClientError as exc:
        code = exc.response.get("Error", {}).get("Code", "")
        if code in {"AccessDeniedException", "UnauthorizedOperation"}:
            return {
                "ok": False,
                "error": "INSUFFICIENT_BUDGETS_PERMISSIONS",
                "account_id": account_id,
                "message": f"IAM lacks budgets:ViewBudget/ModifyBudget permission: {exc}",
            }
        if code != "NotFoundException":
            return {"ok": False, "error": code or "BUDGET_DESCRIBE_ERROR", "message": str(exc)}

    subscribers = []
    if alert_email and alert_email.strip():
        subscribers.append({"SubscriptionType": "EMAIL", "Address": alert_email.strip()})
    else:
        # Attempt to attach OptiMintAlertsTopic SNS ARN if deployed
        try:
            sns = boto3.client("sns")
            topics = sns.list_topics().get("Topics", [])
            topic_arn = next(
                (t["TopicArn"] for t in topics if t["TopicArn"].endswith(":OptiMintAlertsTopic")),
                None,
            )
            if topic_arn:
                subscribers.append({"SubscriptionType": "SNS", "Address": topic_arn})
        except Exception:
            pass

    notifications = []
    if subscribers:
        notifications = [
            {
                "Notification": {
                    "NotificationType": "ACTUAL",
                    "ComparisonOperator": "GREATER_THAN",
                    "Threshold": 80.0,
                    "ThresholdType": "PERCENTAGE",
                },
                "Subscribers": subscribers,
            },
            {
                "Notification": {
                    "NotificationType": "FORECASTED",
                    "ComparisonOperator": "GREATER_THAN",
                    "Threshold": 100.0,
                    "ThresholdType": "PERCENTAGE",
                },
                "Subscribers": subscribers,
            },
        ]

    budget_def = {
        "BudgetName": budget_name,
        "BudgetLimit": {"Amount": limit_usd, "Unit": "USD"},
        "TimeUnit": "MONTHLY",
        "BudgetType": "COST",
    }

    try:
        kwargs: dict[str, Any] = {"AccountId": account_id, "Budget": budget_def}
        if notifications:
            kwargs["NotificationsWithSubscribers"] = notifications
        budgets.create_budget(**kwargs)
        return {
            "ok": True,
            "status": "CREATED",
            "account_id": account_id,
            "budget_name": budget_name,
            "limit_usd": limit_usd,
            "subscribers_count": len(subscribers),
        }
    except ClientError as exc:
        code = exc.response.get("Error", {}).get("Code", "BUDGET_CREATE_ERROR")
        return {
            "ok": False,
            "error": code,
            "account_id": account_id,
            "message": f"Unable to create AWS Budget ({code}): {exc}",
        }


def main() -> int:
    parser = argparse.ArgumentParser(description="OptiMint $1.00 USD Monthly AWS Budget Guard")
    parser.add_argument("--budget-name", default="OptiMint-ZeroCost-Guard-1USD")
    parser.add_argument("--limit-usd", default="1.0")
    parser.add_argument("--email", default="", help="Optional alert email address")
    args = parser.parse_args()

    result = ensure_monthly_budget(
        budget_name=args.budget_name,
        limit_usd=args.limit_usd,
        alert_email=args.email or None,
    )
    print(json.dumps(result, indent=2))
    return 0 if result.get("ok") else 1


if __name__ == "__main__":
    raise SystemExit(main())
