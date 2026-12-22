package com.xgeorge.cheki.core

import org.json.JSONObject

/** Вход в один аккаунт ФНС. [device] — описание устройства, которое сайт сам создал при входе. */
data class Session(
    val access: String,
    val refresh: String,
    val device: String,
    val userAgent: String,
) {
    fun toJson(): String = JSONObject()
        .put("access", access).put("refresh", refresh)
        .put("device", device).put("userAgent", userAgent).toString()

    /** Ключи не должны попасть в журнал или в текст ошибки. */
    override fun toString() = "Session(•••)"

    companion object {
        fun fromJson(s: String): Session = JSONObject(s).let {
            Session(it.getString("access"), it.getString("refresh"), it.getString("device"), it.getString("userAgent"))
        }
    }
}
