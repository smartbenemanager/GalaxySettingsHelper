package local.goodlock.updatecontrol

/** A single user action applies both settings and restores earlier values on failure. */
internal object UpdateGroupControl {
    fun change(enabled: Boolean, read: (UpdatePackage) -> Boolean?, write: (UpdatePackage, Boolean) -> Unit) {
        val before = UpdatePackage.entries.associateWith { target ->
            checkNotNull(read(target)) { "두 업데이트 패키지가 모두 설치되어 있어야 변경할 수 있습니다." }
        }
        val attempted = mutableListOf<UpdatePackage>()
        try {
            before.forEach { (target, previous) ->
                if (previous != enabled) {
                    // Include a command that may have applied before its connection failed.
                    attempted += target
                    write(target, enabled)
                }
                check(read(target) == enabled) { "${target.title} 변경 결과를 확인하지 못했습니다." }
            }
        } catch (failure: Exception) {
            val rollbackFailures = attempted.asReversed().mapNotNull { target ->
                runCatching {
                    val previous = before.getValue(target)
                    if (read(target) != previous) write(target, previous)
                    check(read(target) == previous)
                }.exceptionOrNull()
            }
            val message = if (rollbackFailures.isEmpty())
                "두 설정을 함께 바꾸지 못해 이전 상태로 되돌렸습니다."
            else "일부 설정만 변경되었을 수 있습니다. 현재 상태를 확인하고 다시 시도해 주세요."
            throw IllegalStateException(message, failure).apply {
                rollbackFailures.forEach { addSuppressed(it) }
            }
        }
    }
}
