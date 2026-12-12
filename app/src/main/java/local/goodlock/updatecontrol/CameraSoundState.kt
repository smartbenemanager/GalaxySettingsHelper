package local.goodlock.updatecontrol

internal enum class CameraSoundState(val label: String) {
    MUTED("무음 설정됨 · 0"),
    SOUND_ON("셔터음 켜짐 · 1"),
    DEFAULT("시스템 기본값 · 설정값 없음"),
    UNKNOWN("알 수 없는 설정값"),
    ;

    companion object {
        const val SETTING_KEY = "csc_pref_camera_forced_shuttersound_key"

        fun fromValue(value: String?): CameraSoundState = when (value) {
            "0" -> MUTED
            "1" -> SOUND_ON
            null -> DEFAULT
            else -> UNKNOWN
        }
    }
}
