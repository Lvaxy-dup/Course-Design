from __future__ import annotations

import asyncio
import time
import uuid

from redis.asyncio import Redis

RATE_SCRIPT = """
local clock = redis.call('TIME')
local window = tonumber(ARGV[1])
local bucket = math.floor(tonumber(clock[1]) / window)
local previous = tonumber(redis.call('HGET', KEYS[1], 'bucket'))
local n = 1
if previous == bucket then
    n = redis.call('HINCRBY', KEYS[1], 'count', 1)
else
    redis.call('HSET', KEYS[1], 'bucket', bucket, 'count', 1)
end
redis.call('EXPIRE', KEYS[1], window + 1)
return n
"""
ADMIT_SCRIPT = """
local clock = redis.call('TIME')
local now = tonumber(clock[1]) + tonumber(clock[2]) / 1000000
redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now)
if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[1]) then return 0 end
redis.call('ZADD', KEYS[1], now + tonumber(ARGV[2]), ARGV[3])
redis.call('EXPIRE', KEYS[1], ARGV[2])
return 1
"""


class Limits:
    def __init__(self, settings):
        self.settings = settings
        self.redis = Redis.from_url(settings.redis_url, socket_connect_timeout=3, socket_timeout=3) if settings.redis_url else None
        self.lock = asyncio.Lock()
        self.rates = {}
        self.slots = {}

    async def start(self):
        if self.redis:
            await self.redis.ping()

    async def close(self):
        if self.redis:
            await self.redis.aclose()

    async def rate(self, key, limit, window=60):
        if self.redis:
            value = await self.redis.eval(RATE_SCRIPT, 1, f"xh:rate:v2:{window}:{key}", window)
            return int(value) <= limit
        bucket = int(time.time()) // window
        async with self.lock:
            self.rates = {k: v for k, v in self.rates.items() if v[1] >= time.time()}
            actual = f"{key}:{bucket}"
            value = self.rates.get(actual, (0, 0))[0] + 1
            self.rates[actual] = (value, time.time() + window)
            return value <= limit

    async def acquire(self):
        token = str(uuid.uuid4())
        ttl = self.settings.turn_timeout + 30
        if self.redis:
            admitted = await self.redis.eval(ADMIT_SCRIPT, 1, "xh:generation:slots", self.settings.max_concurrent, ttl, token)
            return token if admitted else None
        async with self.lock:
            self.slots = {k: expiry for k, expiry in self.slots.items() if expiry > time.time()}
            if len(self.slots) >= self.settings.max_concurrent:
                return None
            self.slots[token] = time.time() + ttl
            return token

    async def release(self, token):
        if self.redis:
            await self.redis.zrem("xh:generation:slots", token)
        else:
            async with self.lock:
                self.slots.pop(token, None)
