-- KEYS[1] = rate limit key
-- ARGV[1] = now millis
-- ARGV[2] = window millis
-- ARGV[3] = max requests
-- ARGV[4] = ttl seconds
-- ARGV[5] = member
local key = KEYS[1]
local now = tonumber(ARGV[1])
local windowMillis = tonumber(ARGV[2])
local maxRequests = tonumber(ARGV[3])
local ttlSeconds = tonumber(ARGV[4])
local member = ARGV[5]

redis.call('ZREMRANGEBYSCORE', key, 0, now - windowMillis)
local current = tonumber(redis.call('ZCARD', key))
if current >= maxRequests then
    redis.call('EXPIRE', key, ttlSeconds)
    return 0
end

redis.call('ZADD', key, now, member)
redis.call('EXPIRE', key, ttlSeconds)
return 1
