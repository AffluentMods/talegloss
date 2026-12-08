import logging
import ssl
from pathlib import Path
from unittest.mock import MagicMock, patch

import httpx
import pytest

from talegloss.gpu_worker.__main__ import build_ssl_context, load_config, resolve_tls_config


def test_resolve_tls_config_defaults_none():
    assert resolve_tls_config(cfg={}, env={}) == (None, None, None)


def test_resolve_tls_config_precedence():
    cfg = {
        "CA": "/cfg/ca.crt",
        "CLIENT_CERT": "/cfg/client.crt",
        "CLIENT_KEY": "/cfg/client.key",
    }
    env = {
        "TALEGLOSS_CA": "/env/ca.crt",
        "TALEGLOSS_CLIENT_CERT": "/env/client.crt",
        "TALEGLOSS_CLIENT_KEY": "/env/client.key",
    }
    # Config file used when CLI and env absent
    assert resolve_tls_config(cfg=cfg, env={}) == (
        "/cfg/ca.crt",
        "/cfg/client.crt",
        "/cfg/client.key",
    )
    # Env overrides config file
    assert resolve_tls_config(cfg=cfg, env=env) == (
        "/env/ca.crt",
        "/env/client.crt",
        "/env/client.key",
    )
    # CLI overrides env and config file
    assert resolve_tls_config(
        ca="/cli/ca.crt",
        client_cert="/cli/client.crt",
        client_key="/cli/client.key",
        cfg=cfg,
        env=env,
    ) == ("/cli/ca.crt", "/cli/client.crt", "/cli/client.key")


def test_resolve_tls_config_accepts_prefixed_keys_in_env_file(tmp_path: Path):
    env_file = tmp_path / "gpu-worker.env"
    env_file.write_text(
        'TALEGLOSS_CLIENT_CERT="C:\\certs\\worker.crt"\n'
        'TALEGLOSS_CLIENT_KEY="C:\\certs\\worker.key"\n',
        encoding="utf-8",
    )
    cfg = load_config(env_file)
    assert resolve_tls_config(cfg=cfg, env={}) == (
        None,
        "C:\\certs\\worker.crt",
        "C:\\certs\\worker.key",
    )


def test_build_ssl_context_key_without_cert_raises():
    with pytest.raises(ValueError, match="CLIENT_CERT"):
        build_ssl_context(ca=None, client_cert=None, client_key="dummy.key")


def test_build_ssl_context_missing_cert_file_raises(tmp_path: Path):
    missing = str(tmp_path / "missing.crt")
    with pytest.raises(FileNotFoundError, match="Client certificate file not found"):
        build_ssl_context(ca=None, client_cert=missing, client_key=None)


def test_build_ssl_context_missing_key_file_raises(tmp_path: Path):
    cert = tmp_path / "client.crt"
    cert.write_text("dummy", encoding="utf-8")
    missing_key = str(tmp_path / "missing.key")
    with pytest.raises(FileNotFoundError, match="Client key file not found"):
        build_ssl_context(ca=None, client_cert=str(cert), client_key=missing_key)


def test_build_ssl_context_loads_cert_chain_and_never_logs_key(tmp_path: Path, caplog):
    cert = tmp_path / "client.crt"
    key = tmp_path / "secret-private-key-name.key"
    cert.write_text("CERT", encoding="utf-8")
    key.write_text("PRIVATE-KEY-MATERIAL", encoding="utf-8")

    fake_ctx = MagicMock(spec=ssl.SSLContext)
    with patch("truststore.SSLContext", return_value=fake_ctx):
        with caplog.at_level(logging.INFO, logger="talegloss.gpu_worker"):
            ctx = build_ssl_context(ca=None, client_cert=str(cert), client_key=str(key))

    assert ctx is fake_ctx
    fake_ctx.load_cert_chain.assert_called_once_with(certfile=str(cert), keyfile=str(key))
    assert "client certificate authentication enabled" in caplog.text
    assert "PRIVATE-KEY-MATERIAL" not in caplog.text
    assert "secret-private-key-name.key" not in caplog.text


def test_build_ssl_context_without_client_cert_works_with_httpx():
    ctx = build_ssl_context(ca=None, client_cert=None, client_key=None)
    client = httpx.AsyncClient(base_url="https://example.invalid", verify=ctx)
    assert client is not None
