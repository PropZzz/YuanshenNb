package app.shixu.core.network

import javax.inject.Inject
import javax.inject.Singleton

/**
 * 令牌存储抽象；P4 阶段将替换为基于 Android Keystore + EncryptedDataStore 的持久化安全实现。
 */
interface TokenStore {
    suspend fun warmUp() {}
    fun accessToken(): String?
    fun refreshToken(): String?
    fun saveTokens(accessToken: String, refreshToken: String)
    fun clear()
    fun snapshot(): TokenSnapshot
    fun saveRefreshedTokens(expectedGeneration: Long, accessToken: String, refreshToken: String): Boolean
    fun clearIfGeneration(expectedGeneration: Long): Boolean
}

data class TokenSnapshot(val generation: Long, val access: String?, val refresh: String?)

@Singleton
class InMemoryTokenStore @Inject constructor() : TokenStore {
    @Volatile
    private var access: String? = null

    @Volatile
    private var refresh: String? = null
    private var generation = 0L

    override fun accessToken(): String? = access

    override fun refreshToken(): String? = refresh

    @Synchronized
    override fun saveTokens(accessToken: String, refreshToken: String) {
        generation++
        access = accessToken
        refresh = refreshToken
    }

    @Synchronized
    override fun clear() {
        generation++
        access = null
        refresh = null
    }
    @Synchronized override fun snapshot() = TokenSnapshot(generation, access, refresh)
    @Synchronized override fun saveRefreshedTokens(expectedGeneration: Long, accessToken: String, refreshToken: String): Boolean {
        if (generation != expectedGeneration) return false
        access = accessToken; refresh = refreshToken
        return true
    }
    @Synchronized override fun clearIfGeneration(expectedGeneration: Long): Boolean {
        if (generation != expectedGeneration) return false
        clear(); return true
    }
}
