-- KEYS[1]: stockKey, KEYS[2]: orderUserSetKey
-- ARGV[1]: userId (string)
redis.call('INCR', KEYS[1])
redis.call('SREM', KEYS[2], ARGV[1])
return 1
