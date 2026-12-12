package local.goodlock.updatecontrol

/** Restore only a switch enabled by this operation, including failure and cancellation. */
internal object TemporaryToggle {
    fun <T> run(initiallyEnabled: Boolean, write: (Boolean) -> Unit,
                rememberRestore: () -> Unit, forgetRestore: () -> Unit, block: () -> T): T {
        if (initiallyEnabled) return block()
        rememberRestore()
        var operationFailure: Throwable? = null
        try {
            write(true)
            return block()
        } catch (failure: Throwable) {
            operationFailure = failure
            throw failure
        } finally {
            try {
                write(false)
                forgetRestore()
            } catch (restoreFailure: Throwable) {
                operationFailure?.let { restoreFailure.addSuppressed(it) }
                throw IllegalStateException("무선 디버깅을 끄지 못했습니다. 직접 꺼 주세요.", restoreFailure)
            }
        }
    }
}
