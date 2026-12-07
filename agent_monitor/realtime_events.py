"""Lightweight, revocation-checked Server-Sent Events (SSE) push bus.

Broadcasts opaque state-transition wakeups only (never transcripts, prompts,
credentials, or file paths). Clients re-read authorized endpoints on wakeup
and stay completely quiet when idle.
"""
from __future__ import annotations

import asyncio
import json
import threading
import time
from typing import Any, Callable

from fastapi import HTTPException, Request
from fastapi.responses import StreamingResponse

from .store import iso

ALLOWED_EVENT_KINDS = frozenset({"snapshot", "interaction", "reply", "stream", "action"})
MAX_SUBSCRIBERS = 64
KEEPALIVE_SECONDS = 12.0


class _Subscriber:
    __slots__ = ("loop", "queue", "closed")

    def __init__(self, loop: asyncio.AbstractEventLoop):
        self.loop = loop
        self.queue: asyncio.Queue[dict[str, Any] | None] = asyncio.Queue(maxsize=32)
        self.closed = False

    def push_threadsafe(self, event: dict[str, Any] | None) -> None:
        if self.closed:
            return
        try:
            self.loop.call_soon_threadsafe(self._enqueue, event)
        except RuntimeError:
            self.closed = True

    def _enqueue(self, event: dict[str, Any] | None) -> None:
        if self.closed:
            return
        if event is None:
            self.closed = True
            while not self.queue.empty():
                try:
                    self.queue.get_nowait()
                except asyncio.QueueEmpty:
                    break
            try:
                self.queue.put_nowait(None)
            except asyncio.QueueFull:
                pass
            return
        if self.queue.full():
            try:
                self.queue.get_nowait()
            except asyncio.QueueEmpty:
                pass
        try:
            self.queue.put_nowait(event)
        except asyncio.QueueFull:
            pass


class EventBus:
    """Thread-safe pub/sub wakeup bus bridging synchronous SQLite writes to async SSE streams."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._seq = 0
        self._closed = False
        self._subscribers: set[_Subscriber] = set()

    @property
    def current_seq(self) -> int:
        with self._lock:
            return self._seq

    def publish(self, kind: str, *, task_id: str = "") -> int:
        if kind not in ALLOWED_EVENT_KINDS:
            kind = "snapshot"
        clean_task = task_id[:500] if isinstance(task_id, str) and not any(ord(c) < 32 for c in task_id) else ""
        with self._lock:
            if self._closed:
                return self._seq
            self._seq += 1
            seq = self._seq
            targets = list(self._subscribers)
        if not targets:
            return seq
        payload: dict[str, Any] = {
            "seq": seq,
            "kind": kind,
            "ts": iso(),
        }
        if clean_task:
            payload["task_id"] = clean_task
        for sub in targets:
            sub.push_threadsafe(payload)
        return seq

    def subscribe(self, loop: asyncio.AbstractEventLoop) -> tuple[_Subscriber, int]:
        with self._lock:
            if self._closed:
                raise HTTPException(503, "实时事件通道正在关闭")
            if len(self._subscribers) >= MAX_SUBSCRIBERS:
                raise HTTPException(429, "实时推送连接数已达上限，请稍后重试")
            sub = _Subscriber(loop)
            self._subscribers.add(sub)
            return sub, self._seq

    def unsubscribe(self, sub: _Subscriber) -> None:
        sub.closed = True
        with self._lock:
            self._subscribers.discard(sub)

    def close(self) -> None:
        with self._lock:
            self._closed = True
            targets = list(self._subscribers)
            self._subscribers.clear()
        for sub in targets:
            sub.push_threadsafe(None)


def _format_sse(event_name: str, data: dict[str, Any]) -> str:
    encoded = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    return f"event: {event_name}\ndata: {encoded}\n\n"


async def stream_sse_events(
    request: Request,
    bus: EventBus,
    *,
    is_authorized: Callable[[], bool],
    max_events: int = 0,
    max_seconds: float = 180.0,
):
    loop = asyncio.get_running_loop()
    sub, initial_seq = bus.subscribe(loop)
    bounded_seconds = max(0.2, min(300.0, float(max_seconds)))
    deadline = time.monotonic() + bounded_seconds
    delivered = 0
    try:
        yield _format_sse("connected", {"seq": initial_seq, "ts": iso()})
        if max_events == 1 and initial_seq >= 0:
            # Wait up to bounded_seconds for one pushed event when max_events == 1.
            pass
        while not sub.closed:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                break
            if await request.is_disconnected():
                break
            if not is_authorized():
                yield _format_sse("revoked", {"ts": iso()})
                break
            wait_time = min(KEEPALIVE_SECONDS, remaining)
            try:
                item = await asyncio.wait_for(sub.queue.get(), timeout=wait_time)
            except asyncio.TimeoutError:
                if not is_authorized():
                    yield _format_sse("revoked", {"ts": iso()})
                    break
                yield ": keepalive\n\n"
                continue
            if item is None:
                break
            if not is_authorized():
                yield _format_sse("revoked", {"ts": iso()})
                break
            yield _format_sse("update", item)
            delivered += 1
            if max_events > 0 and delivered >= max_events:
                break
    finally:
        bus.unsubscribe(sub)


def sse_response(generator) -> StreamingResponse:
    return StreamingResponse(
        generator,
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-store",
            "X-Accel-Buffering": "no",
            "Connection": "keep-alive",
        },
    )
