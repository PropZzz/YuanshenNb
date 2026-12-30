package app.shixu.feature.focus

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.shixu.core.ui.components.GlacierAlertDialog
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun FocusAutoStartPrompt(prompt: UpcomingAutoStartPrompt?, autoStartEnabled: Boolean, currentTitle: String?, zone: ZoneId, onStart: () -> Unit, onSkip: () -> Unit, paused: Boolean = false) {
 if (prompt == null) return
 val seconds = prompt.remainingSeconds
 val countdown = "%02d:%02d".format(seconds / 60, seconds % 60)
 val fmt = DateTimeFormatter.ofPattern("HH:mm")
 val category = when (prompt.item.category.value) { "deep_work" -> "深度工作"; "meeting" -> "协同会议"; "urgent" -> "紧急任务"; else -> "日常事务" }
 val load = when (prompt.item.cognitiveLoad.value) { "high" -> "高认知负荷"; "medium" -> "中等负荷"; else -> "轻量任务" }
 GlacierAlertDialog(
  onDismissRequest = onSkip,
  title = { Text(if (prompt.error != null) "自动开始失败" else "日程专注提示") },
  text = { Column {
   Text(prompt.item.title)
   Text(fmt.format(prompt.item.startAt.atZoneSameInstant(zone)) + " — " + fmt.format(prompt.item.endAt.atZoneSameInstant(zone)))
   Text(category + " · " + load)
   Text(when {
    prompt.conflict && paused -> "当前计时已暂停。切换到新日程会清除已计时长。"
    prompt.conflict -> "当前正在进行《" + (currentTitle ?: "当前计时") + "》。确认切换前保持当前计时。"
    prompt.late -> "《" + prompt.item.title + "》已开始 " + prompt.lateMinutes + " 分钟，是否立即开始计时？"
    seconds == 0L -> "已到计划开始时间，等待你确认开始"
    autoStartEnabled -> "将在 " + countdown + " 后准时自动开始专注"
    else -> "将在 " + countdown + " 后开始（自动计时已关闭）"
   })
   prompt.error?.let { Text(it + "，请手动重试。") }
  } },
  confirmButton = {
   TextButton(onClick = onStart) {
    Text(
     if (prompt.conflict) "结束并切换" else if (prompt.error != null) "手动重试" else "立即开始",
     maxLines = 1,
     softWrap = false,
    )
   }
  },
  dismissButton = {
   TextButton(onClick = onSkip) {
    Text(
     if (prompt.conflict && paused) "保留暂停" else if (prompt.conflict) "继续当前" else if (prompt.late) "暂不开始" else "跳过本次",
     maxLines = 1,
     softWrap = false,
    )
   }
  },
 )
}
