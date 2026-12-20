"""Cryptographic primitives and atomic ₹1 Merkle voucher engine for OptiMint.

All signatures use ECDSA SECP256R1 (P-256) with SHA-256 via the Python
`cryptography` library and deterministic sandbox issuer keys (never AWS KMS).
All monetary units and vouchers are strictly SANDBOX / SIMULATED.
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import secrets
import uuid
from typing import Any

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

MAX_HOP_LIMIT = 5
MAX_MINT_INR = 50000
SANDBOX_LABEL = "SANDBOX / SIMULATED"
_DEFAULT_ISSUER_SEED = "optimint-sandbox-issuer-p256-v1"

# SECP256R1 curve order (NIST P-256)
_P256_ORDER = int(
    "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16
)


class CryptoVaultError(ValueError):
    """Base validation error for cryptographic and Merkle voucher operations."""


class HopLimitExceededError(CryptoVaultError):
    """Raised when a transfer hop chain exceeds MAX_HOP_LIMIT (5)."""


def canonical_json(payload: Any) -> bytes:
    """Serialize payload deterministically to UTF-8 JSON bytes."""
    return json.dumps(payload, sort_keys=True, separators=(",", ":")).encode("utf-8")


def get_sandbox_issuer_private_key() -> ec.EllipticCurvePrivateKey:
    """Load or deterministically derive the sandbox ECDSA P-256 issuer keypair."""
    pem_env = os.environ.get("OPTIMINT_ISSUER_PRIVATE_KEY_PEM", "").strip()
    if pem_env:
        key = serialization.load_pem_private_key(pem_env.encode("utf-8"), password=None)
        if not isinstance(key, ec.EllipticCurvePrivateKey):
            raise CryptoVaultError("Issuer private key must be an EC key")
        return key

    seed = os.environ.get("OPTIMINT_ISSUER_SEED", _DEFAULT_ISSUER_SEED).encode("utf-8")
    digest = hashlib.sha256(seed).digest()
    private_value = (int.from_bytes(digest, "big") % (_P256_ORDER - 1)) + 1
    return ec.derive_private_key(private_value, ec.SECP256R1())


def get_sandbox_issuer_public_key_pem() -> str:
    """Return the PEM-encoded public key for the sandbox issuer."""
    pub = get_sandbox_issuer_private_key().public_key()
    return pub.public_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("utf-8")


def generate_holder_keypair() -> tuple[ec.EllipticCurvePrivateKey, str]:
    """Generate an ephemeral ECDSA P-256 keypair and PEM public key for a holder."""
    priv = ec.generate_private_key(ec.SECP256R1())
    pub_pem = priv.public_key().public_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("utf-8")
    return priv, pub_pem


def compute_nonce_hash(nonce: str) -> str:
    """Compute canonical SHA-256 hex digest for a transfer nonce."""
    if not isinstance(nonce, str) or not nonce.strip():
        raise CryptoVaultError("nonce must be a non-empty string")
    return hashlib.sha256(nonce.strip().encode("utf-8")).hexdigest()


def compute_leaf_hash(voucher_id: str, index: int, nonce: str, amount_inr: int = 1) -> str:
    """Compute SHA-256 hex hash of a single atomic ₹1 Merkle leaf."""
    material = f"{voucher_id}|{index}|{amount_inr}|{nonce}".encode("utf-8")
    return hashlib.sha256(material).hexdigest()


def build_merkle_root(leaf_hashes: list[str]) -> str:
    """Compute deterministic binary SHA-256 Merkle root from leaf hex hashes."""
    if not leaf_hashes:
        raise CryptoVaultError("Cannot compute Merkle root for empty leaf list")
    level = [bytes.fromhex(h) for h in leaf_hashes]
    while len(level) > 1:
        if len(level) % 2 == 1:
            level.append(level[-1])
        next_level: list[bytes] = []
        for idx in range(0, len(level), 2):
            next_level.append(hashlib.sha256(level[idx] + level[idx + 1]).digest())
        level = next_level
    return level[0].hex()


def sign_payload(
    payload: dict[str, Any], private_key: ec.EllipticCurvePrivateKey | None = None
) -> str:
    """Sign a canonical JSON payload with ECDSA P-256 SHA-256 and return base64."""
    key = private_key or get_sandbox_issuer_private_key()
    sig_bytes = key.sign(canonical_json(payload), ec.ECDSA(hashes.SHA256()))
    return base64.b64encode(sig_bytes).decode("ascii")


def verify_signature(
    payload: dict[str, Any],
    signature_b64: str,
    public_key_pem: str | None = None,
) -> bool:
    """Verify a base64 ECDSA P-256 SHA-256 signature against payload."""
    if not isinstance(signature_b64, str) or not signature_b64.strip():
        return False
    try:
        sig_bytes = base64.b64decode(signature_b64.strip(), validate=True)
        if public_key_pem:
            pub_key = serialization.load_pem_public_key(public_key_pem.encode("utf-8"))
            if not isinstance(pub_key, ec.EllipticCurvePublicKey):
                return False
        else:
            pub_key = get_sandbox_issuer_private_key().public_key()
        pub_key.verify(sig_bytes, canonical_json(payload), ec.ECDSA(hashes.SHA256()))
        return True
    except (InvalidSignature, ValueError, TypeError):
        return False


def validate_hop_chain(hop_chain: Any) -> list[str]:
    """Validate offline multi-hop chain and enforce strict max hop limit of 5."""
    if not isinstance(hop_chain, list) or not hop_chain:
        raise CryptoVaultError("hop_chain must be a non-empty list of hop identifiers")
    cleaned = [str(hop).strip() for hop in hop_chain]
    if any(not hop for hop in cleaned):
        raise CryptoVaultError("hop_chain entries must be non-empty strings")
    if len(cleaned) > MAX_HOP_LIMIT:
        raise HopLimitExceededError(
            f"hop_chain length {len(cleaned)} exceeds max limit of {MAX_HOP_LIMIT}"
        )
    return cleaned


def transfer_signing_payload(
    voucher_id: str, nonce: str, hop_chain: list[str], amount_inr: int
) -> dict[str, Any]:
    """Build canonical payload dictionary for offline transfer signatures."""
    return {
        "voucher_id": voucher_id,
        "nonce": nonce,
        "hop_chain": hop_chain,
        "amount_inr": amount_inr,
    }


def sign_transfer(
    voucher_id: str,
    nonce: str,
    hop_chain: list[str],
    amount_inr: int,
    private_key: ec.EllipticCurvePrivateKey | None = None,
) -> str:
    """Sign an offline transfer payload using ECDSA P-256 SHA-256."""
    cleaned_hops = validate_hop_chain(hop_chain)
    payload = transfer_signing_payload(voucher_id, nonce, cleaned_hops, amount_inr)
    return sign_payload(payload, private_key=private_key)


def verify_transfer_signature(
    voucher_id: str,
    nonce: str,
    hop_chain: list[str],
    amount_inr: int,
    signature_b64: str,
    public_key_pem: str | None = None,
) -> bool:
    """Verify ECDSA P-256 signature for an offline transfer."""
    payload = transfer_signing_payload(voucher_id, nonce, hop_chain, amount_inr)
    return verify_signature(payload, signature_b64, public_key_pem=public_key_pem)


def consent_signing_payload(
    holder_id: str,
    cached_balance_inr: int,
    idle_days: int,
    protected_principal_floor: int,
    proposed_sweep_inr: int,
    liquidity_preference: str,
    payout_preference: str,
) -> dict[str, Any]:
    """Build canonical payload dictionary for holder sweep consent signatures."""
    return {
        "holder_id": holder_id,
        "cached_balance_inr": cached_balance_inr,
        "idle_days": idle_days,
        "protected_principal_floor": protected_principal_floor,
        "proposed_sweep_inr": proposed_sweep_inr,
        "liquidity_preference": liquidity_preference,
        "payout_preference": payout_preference,
        "sandbox_mode": True,
    }


def mint_atomic_voucher(
    holder_id: str, amount_inr: int, voucher_id: str | None = None
) -> dict[str, Any]:
    """Mint an integer rupee amount into atomic ₹1 Merkle leaves and sign it."""
    if not isinstance(holder_id, str) or not holder_id.strip():
        raise CryptoVaultError("holder_id must be a non-empty string")
    if isinstance(amount_inr, bool) or not isinstance(amount_inr, int):
        raise CryptoVaultError("amount_inr must be a positive integer")
    if amount_inr < 1 or amount_inr > MAX_MINT_INR:
        raise CryptoVaultError(
            f"amount_inr must be an integer between 1 and {MAX_MINT_INR}"
        )

    vid = voucher_id or f"vch-{uuid.uuid4().hex[:16]}"
    leaves: list[dict[str, Any]] = []
    leaf_hashes: list[str] = []

    for index in range(amount_inr):
        nonce = f"{vid}-L{index:05d}-{secrets.token_hex(6)}"
        nonce_hash = compute_nonce_hash(nonce)
        leaf_hash = compute_leaf_hash(vid, index, nonce, 1)
        leaves.append(
            {
                "index": index,
                "amount_inr": 1,
                "nonce": nonce,
                "nonce_hash": nonce_hash,
                "leaf_hash": leaf_hash,
            }
        )
        leaf_hashes.append(leaf_hash)

    merkle_root = build_merkle_root(leaf_hashes)
    envelope = {
        "voucher_id": vid,
        "holder_id": holder_id.strip(),
        "amount_inr": amount_inr,
        "leaf_count": amount_inr,
        "merkle_root": merkle_root,
        "max_hops": MAX_HOP_LIMIT,
        "sandbox_mode": True,
        "sandbox_label": SANDBOX_LABEL,
    }
    issuer_signature = sign_payload(envelope)
    return {
        **envelope,
        "issuer_signature": issuer_signature,
        "issuer_public_key_pem": get_sandbox_issuer_public_key_pem(),
        "leaves": leaves,
    }
