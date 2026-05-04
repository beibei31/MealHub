-- ARGV[1] = voucherId
-- ARGV[2] = userId
local voucherId = ARGV[1]
local userId = ARGV[2]

local stockKey = 'seckill:stock:' .. voucherId
local orderUserSetKey = 'seckill:order:user:' .. voucherId

local stock = tonumber(redis.call('GET', stockKey))
if stock == nil or stock <= 0 then
    return 1
end

if redis.call('SISMEMBER', orderUserSetKey, userId) == 1 then
    return 2
end

redis.call('DECR', stockKey)
redis.call('SADD', orderUserSetKey, userId)
return 0
