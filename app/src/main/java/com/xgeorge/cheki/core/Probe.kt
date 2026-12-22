package com.xgeorge.cheki.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Смотрит, выполнен ли вход на открытой странице сайта ФНС. Сайт хранит ключи в localStorage:
 * `auth.token`, `refresh.token` и описание устройства с полем sourceDeviceId.
 */
object Probe {
    val SCRIPT = """
        (function(){try{
          var un=function(k){var v=localStorage.getItem(k);if(v==null)return '';
            try{var p=JSON.parse(v);if(typeof p==='string')return p;if(p&&p.token)return p.token}catch(e){}return v};
          var find=function(o){if(!o||typeof o!=='object')return null;if(o.sourceDeviceId)return o;
            for(var k in o){var f=find(o[k]);if(f)return f}return null};
          var dev=null,names=Object.keys(localStorage);
          for(var i=0;i<names.length&&!dev;i++){try{dev=find(JSON.parse(localStorage.getItem(names[i])))}catch(e){}}
          if(!dev){var id=un('sourceDeviceId');
            if(id)dev={sourceDeviceId:id,sourceType:'WEB',appVersion:'1.0.0',metaDetails:{userAgent:navigator.userAgent}}}
          return JSON.stringify({access:un('auth.token'),refresh:un('refresh.token'),device:dev,names:names});
        }catch(e){return JSON.stringify({error:String(e)})}})()
    """.trimIndent()

    /** Убирает ключи из браузера: дальше ими пользуется только приложение. На сайте это не «Выйти». */
    const val FORGET = "(function(){try{localStorage.clear();sessionStorage.clear()}catch(e){}return 1})()"

    /** Возвращает, сколько записей осталось: 0 — чисто. */
    const val CLEAN = "(function(){try{localStorage.clear();sessionStorage.clear();return localStorage.length}catch(e){return -1}})()"
    const val LEFT = "(function(){try{return localStorage.length}catch(e){return -1}})()"

    sealed interface State
    data object NotYet : State
    /** Ключи есть, а описания устройства нет: без него ФНС не продлит вход. */
    data class NoDevice(val names: List<String>) : State
    data class Done(val session: Session) : State

    /** [raw] — ответ WebView.evaluateJavascript: строка JSON, внутри которой ещё один JSON. */
    fun parse(raw: String?, userAgent: String): State {
        val o = try {
            JSONObject(JSONArray("[$raw]").getString(0))
        } catch (e: Exception) {
            return NotYet
        }
        val access = o.optString("access")
        val refresh = o.optString("refresh")
        if (access.isEmpty() || refresh.isEmpty()) return NotYet
        val device = o.optJSONObject("device")
        if (device == null) {
            val n = o.optJSONArray("names") ?: JSONArray()
            return NoDevice((0 until n.length()).map { n.getString(it) })
        }
        return Done(Session(access, refresh, device.toString(), userAgent))
    }
}
