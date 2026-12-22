package no.nav.syfo.application.cache

import no.nav.syfo.util.configuredJacksonMapper
import org.slf4j.LoggerFactory
import redis.clients.jedis.RedisClient
import redis.clients.jedis.exceptions.JedisConnectionException
import redis.clients.jedis.params.SetParams

class ValkeyStore(
    private val redisClient: RedisClient,
) {
    val objectMapper = configuredJacksonMapper()

    inline fun <reified T> getObject(
        key: String,
    ): T? {
        return get(key)?.let { it ->
            objectMapper.readValue(it, T::class.java)
        }
    }

    inline fun <reified T> getListObject(key: String): List<T>? {
        val value = get(key)
        return if (value != null) {
            val mapper = objectMapper
            mapper.readValue(
                value,
                mapper.typeFactory.constructCollectionType(ArrayList::class.java, T::class.java)
            )
        } else {
            null
        }
    }

    fun get(
        key: String,
    ): String? {
        try {
            return redisClient.get(key)
        } catch (e: JedisConnectionException) {
            log.warn("Got connection error when fetching from valkey! Continuing without cached value", e)
            return null
        }
    }

    fun <T> setObject(
        expireSeconds: Long,
        key: String,
        value: T,
    ) {
        val valueJson = objectMapper.writeValueAsString(value)
        if (expireSeconds > 0) {
            set(
                expireSeconds = expireSeconds,
                key = key,
                value = valueJson,
            )
        } else {
            val message = "Won't put value into the valkey-cache with expireSeconds=$expireSeconds"
            log.warn(message, Exception(message))
        }
    }

    private fun set(
        expireSeconds: Long,
        key: String,
        value: String,
    ) {
        try {
            redisClient.set(
                key,
                value,
                SetParams().ex(expireSeconds),
            )
        } catch (e: JedisConnectionException) {
            log.warn("Got connection error when storing in valkey! Continue without caching", e)
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(ValkeyStore::class.java)
    }
}
