package com.personal.assistant

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.Tool

/**
 * Claude 가 부를 수 있는 폰 제어 도구 정의 + 실제 실행.
 */
class PhoneTools(private val ctx: Context) {

    private fun tool(name: String, desc: String, props: Map<String, Map<String, Any>> = emptyMap()): Tool =
        Tool.builder()
            .name(name)
            .description(desc)
            .inputSchema(
                Tool.InputSchema.builder()
                    .properties(
                        Tool.InputSchema.Properties.builder().apply {
                            props.forEach { (k, v) -> putAdditionalProperty(k, JsonValue.from(v)) }
                        }.build()
                    )
                    .required(props.keys.toList())
                    .build()
            )
            .build()

    private val str = mapOf("type" to "string")

    val definitions: List<Tool> = listOf(
        tool("find_contact", "이름으로 연락처 전화번호를 찾는다.", mapOf("name" to str)),
        tool("call", "전화를 건다. 반드시 사용자에게 먼저 확인받은 뒤 호출.", mapOf("number" to str)),
        tool("send_sms", "문자를 보낸다. 반드시 받는 사람과 내용을 먼저 확인받은 뒤 호출.",
            mapOf("number" to str, "message" to str)),
        tool("set_alarm", "알람을 맞춘다.", mapOf(
            "hour" to mapOf("type" to "integer", "description" to "0-23"),
            "minute" to mapOf("type" to "integer"),
            "label" to str)),
        tool("set_timer", "타이머를 맞춘다.", mapOf("seconds" to mapOf("type" to "integer"))),
        tool("open_app", "설치된 앱을 이름(예: 카카오톡, 유튜브)으로 연다.", mapOf("app_name" to str)),
        tool("open_url", "웹 주소나 지도 검색 등을 연다.", mapOf("url" to str)),
        tool("flashlight", "손전등을 켜거나 끈다.", mapOf("on" to mapOf("type" to "boolean"))),
        tool("set_volume", "미디어 볼륨을 0-100 으로 맞춘다.", mapOf("percent" to mapOf("type" to "integer"))),
        tool("open_settings", "설정 화면을 연다.", mapOf(
            "page" to mapOf("type" to "string", "enum" to listOf("main", "wifi", "bluetooth", "display", "sound", "battery")))),
        tool("read_screen", "지금 화면에 보이는 글자와 버튼 목록을 읽는다."),
        tool("tap_text", "화면에서 해당 글자가 있는 버튼/항목을 누른다.", mapOf("text" to str)),
        tool("type_text", "현재 입력칸에 글자를 입력한다.", mapOf("text" to str)),
        tool("scroll", "화면을 스크롤한다.", mapOf(
            "direction" to mapOf("type" to "string", "enum" to listOf("up", "down")))),
        tool("system_action", "시스템 버튼 동작.", mapOf(
            "action" to mapOf("type" to "string",
                "enum" to listOf("back", "home", "recents", "notifications", "quick_settings", "lock_screen", "screenshot")))),
    )

    /** 도구 실행. 결과 문자열을 Claude 에게 돌려줌. 실패 시 예외. */
    fun run(name: String, input: Map<String, Any?>): String {
        fun s(k: String) = input[k]?.toString() ?: error("$k 값이 없어요")
        fun i(k: String) = (input[k] as? Number)?.toInt() ?: s(k).toInt()
        val a11y by lazy {
            PhoneControlService.instance
                ?: error("접근성 서비스가 꺼져 있어요. 설정 > 접근성 > 하루 를 켜 주세요.")
        }

        return when (name) {
            "find_contact" -> findContact(s("name"))
            "call" -> { start(Intent(Intent.ACTION_CALL, Uri.parse("tel:${s("number")}"))); "전화 거는 중" }
            "send_sms" -> {
                val sms = ctx.getSystemService(SmsManager::class.java)
                sms.sendMultipartTextMessage(s("number"), null, sms.divideMessage(s("message")), null, null)
                "문자 보냄"
            }
            "set_alarm" -> {
                start(Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, i("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, i("minute"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input["label"]?.toString() ?: "")
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "알람 설정됨"
            }
            "set_timer" -> {
                start(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, i("seconds"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "타이머 설정됨"
            }
            "open_app" -> openApp(s("app_name"))
            "open_url" -> { start(Intent(Intent.ACTION_VIEW, Uri.parse(s("url")))); "열었어" }
            "flashlight" -> {
                val cm = ctx.getSystemService(CameraManager::class.java)
                val on = input["on"] as? Boolean ?: true
                cm.setTorchMode(cm.cameraIdList.first(), on)
                if (on) "손전등 켬" else "손전등 끔"
            }
            "set_volume" -> {
                val am = ctx.getSystemService(AudioManager::class.java)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, i("percent").coerceIn(0, 100) * max / 100, 0)
                "볼륨 ${i("percent")}%"
            }
            "open_settings" -> {
                start(Intent(when (input["page"]) {
                    "wifi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display" -> Settings.ACTION_DISPLAY_SETTINGS
                    "sound" -> Settings.ACTION_SOUND_SETTINGS
                    "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                    else -> Settings.ACTION_SETTINGS
                }))
                "설정 열었어"
            }
            "read_screen" -> a11y.readScreen()
            "tap_text" -> if (a11y.tapText(s("text"))) "눌렀어" else error("'${s("text")}' 를 화면에서 못 찾았어")
            "type_text" -> if (a11y.typeText(s("text"))) "입력했어" else error("입력칸을 못 찾았어")
            "scroll" -> if (a11y.scroll(input["direction"] != "up")) "스크롤했어" else error("스크롤 실패")
            "system_action" -> if (a11y.globalAction(s("action"))) "완료" else error("지원 안 되는 동작")
            else -> error("모르는 도구: $name")
        }
    }

    private fun start(intent: Intent) = ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun findContact(name: String): String {
        val cursor = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"), null
        ) ?: return "연락처를 읽을 수 없어"
        cursor.use {
            val rows = buildList { while (it.moveToNext() && size < 5) add("${it.getString(0)}: ${it.getString(1)}") }
            return if (rows.isEmpty()) "'$name' 연락처 없음" else rows.joinToString("\n")
        }
    }

    private fun openApp(appName: String): String {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(launcher, 0)
            .firstOrNull { it.loadLabel(pm).toString().contains(appName, ignoreCase = true) }
            ?: error("'$appName' 앱을 못 찾았어")
        start(pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: error("실행할 수 없는 앱"))
        return "${match.loadLabel(pm)} 열었어"
    }
}
