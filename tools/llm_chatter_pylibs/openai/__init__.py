"""Pure-stdlib OpenAI-compatible SDK shim for Android (zero pydantic-core / httpx).

Supports OpenAI, OpenAI-compatible domestic providers (SiliconFlow, Zhipu BigModel,
ModelScope, DeepSeek, Qwen, Hunyuan, vLLM, llama.cpp), Google Gemini's OpenAI
endpoint, OpenRouter, and Ollama with full compatibility for mod-llm-chatter's
llm_compat.py error recovery and response parsing.
"""
from __future__ import annotations

import json
import os
import socket
import ssl
import urllib.error
import urllib.request
from types import SimpleNamespace
from typing import Any


class APIError(Exception):
    def __init__(self, message: str, *, status_code: int | None = None, body: Any = None):
        self.message = message
        self.status_code = status_code
        self.body = body
        self.response = SimpleNamespace(status_code=status_code) if status_code is not None else None
        super().__init__(message)


class APIStatusError(APIError):
    pass


class BadRequestError(APIStatusError):
    pass


class AuthenticationError(APIStatusError):
    pass


class PermissionDeniedError(APIStatusError):
    pass


class NotFoundError(APIStatusError):
    pass


class UnprocessableEntityError(APIStatusError):
    pass


class RateLimitError(APIStatusError):
    pass


class InternalServerError(APIStatusError):
    pass


class APIConnectionError(APIError):
    pass


class APITimeoutError(APIConnectionError):
    pass


def _ssl_context() -> ssl.SSLContext:
    cafile = os.environ.get("SSL_CERT_FILE")
    if cafile and os.path.isfile(cafile):
        return ssl.create_default_context(cafile=cafile)
    return ssl.create_default_context()


def _status_exception(status: int, body: Any, fallback: str) -> APIStatusError:
    message = fallback
    if isinstance(body, dict):
        err = body.get("error")
        if isinstance(err, dict) and err.get("message"):
            message = f"Error code: {status} - {err['message']}"
        elif body.get("message"):
            message = f"Error code: {status} - {body['message']}"
        elif body.get("detail"):
            message = f"Error code: {status} - {body['detail']}"
    elif isinstance(body, str) and body.strip():
        message = f"Error code: {status} - {body.strip()[:400]}"

    cls_map = {
        400: BadRequestError,
        401: AuthenticationError,
        403: PermissionDeniedError,
        404: NotFoundError,
        422: UnprocessableEntityError,
        429: RateLimitError,
    }
    cls = cls_map.get(status, InternalServerError if status >= 500 else APIStatusError)
    return cls(message, status_code=status, body=body)


class _AttrDict:
    """Allows both attribute access (resp.choices[0].message.content) and .model_dump()."""

    def __init__(self, data: dict[str, Any]):
        self._data = data
        for key, value in data.items():
            setattr(self, key, _wrap(value))

    def __getattr__(self, name: str) -> Any:
        return None

    def get(self, key: str, default: Any = None) -> Any:
        return self._data.get(key, default)

    def model_dump(self) -> dict[str, Any]:
        return dict(self._data)

    def __repr__(self) -> str:
        return f"_AttrDict({self._data!r})"


def _wrap(value: Any) -> Any:
    if isinstance(value, dict):
        return _AttrDict(value)
    if isinstance(value, list):
        return [_wrap(item) for item in value]
    return value


class _Completions:
    def __init__(self, client: OpenAI):
        self._client = client

    def create(
        self,
        *,
        model: str,
        messages: list[dict[str, Any]],
        extra_body: dict[str, Any] | None = None,
        extra_headers: dict[str, str] | None = None,
        timeout: float | None = None,
        **kwargs: Any,
    ) -> _AttrDict:
        payload: dict[str, Any] = {"model": model, "messages": messages}
        for key, value in kwargs.items():
            if value is not None:
                payload[key] = value
        if extra_body:
            for key, value in extra_body.items():
                if value is not None:
                    payload[key] = value

        url = self._client.base_url.rstrip("/") + "/chat/completions"
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
            "User-Agent": "AzerothDroid-LLMChatter/1.0",
        }
        headers.update(self._client.default_headers)
        if extra_headers:
            headers.update(extra_headers)
        if self._client.api_key:
            headers.setdefault("Authorization", f"Bearer {self._client.api_key}")

        req = urllib.request.Request(
            url,
            data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
            headers=headers,
            method="POST",
        )
        effective_timeout = timeout if timeout is not None else self._client.timeout
        try:
            with urllib.request.urlopen(req, timeout=effective_timeout, context=_ssl_context()) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
        except urllib.error.HTTPError as exc:
            raw_err = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
            try:
                parsed: Any = json.loads(raw_err) if raw_err else None
            except ValueError:
                parsed = raw_err
            raise _status_exception(exc.code, parsed, str(exc)) from exc
        except (TimeoutError, socket.timeout) as exc:
            raise APITimeoutError(f"Request timed out: {exc}") from exc
        except urllib.error.URLError as exc:
            if isinstance(exc.reason, (TimeoutError, socket.timeout)):
                raise APITimeoutError(f"Request timed out: {exc.reason}") from exc
            raise APIConnectionError(f"Connection error: {exc.reason}") from exc
        except OSError as exc:
            raise APIConnectionError(f"Connection error: {exc}") from exc

        try:
            data = json.loads(raw)
        except ValueError as exc:
            raise APIError(f"Invalid JSON response from {url}: {raw[:200]}") from exc
        if not isinstance(data, dict):
            raise APIError(f"Unexpected response payload from {url}")
        return _AttrDict(data)


class _Chat:
    def __init__(self, client: OpenAI):
        self.completions = _Completions(client)


class OpenAI:
    def __init__(
        self,
        *,
        api_key: str | None = None,
        base_url: str | None = None,
        timeout: float = 60.0,
        max_retries: int = 2,
        default_headers: dict[str, str] | None = None,
        **kwargs: Any,
    ):
        del max_retries, kwargs
        self.api_key = api_key if api_key is not None else os.environ.get("OPENAI_API_KEY", "")
        self.base_url = (base_url or "https://api.openai.com/v1").rstrip("/")
        self.timeout = float(timeout) if timeout is not None else 60.0
        self.default_headers = dict(default_headers or {})
        self.chat = _Chat(self)
