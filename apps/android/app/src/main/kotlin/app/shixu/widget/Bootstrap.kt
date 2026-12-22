package app.shixu.widget

import app.shixu.core.data.AuthRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val bootLock = Mutex()
internal suspend fun AuthRepository.ensureBootstrapped() = bootLock.withLock {
    if (sessionState.value is app.shixu.core.data.AppSessionState.Bootstrapping) bootstrap()
}
