package com.phoneuse.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phoneuse.app.ChatGoal
import com.phoneuse.app.ChatGoalStore
import com.phoneuse.i18n.tr
import com.phoneuse.ui.theme.pu

@Composable
internal fun GoalModeChip(goal: ChatGoal, onClick: () -> Unit) {
    Text(
        if (goal.enabled) tr("Goal mode · On", "목표 모드 · 켜짐") else tr("Goal mode", "목표 모드"),
        Modifier.clip(RoundedCornerShape(18.dp))
            .background(if (goal.enabled) pu.accentSoft else pu.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (goal.enabled) pu.accentText else pu.textSub,
    )
}

@Composable
internal fun GoalModeDialog(
    initial: ChatGoal,
    onDismiss: () -> Unit,
    onSave: (ChatGoal) -> Unit,
) {
    var enabled by remember(initial) { mutableStateOf(initial.enabled) }
    var text by remember(initial) { mutableStateOf(initial.text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pu.surface,
        title = { Text(tr("Goal mode for this chat", "이 대화의 목표 모드"), color = pu.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Keep this goal in every AI call", "모든 AI 호출에 이 목표 포함"), Modifier.weight(1f), color = pu.text2)
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(ChatGoalStore.MAX_GOAL_CHARS) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                    label = { Text(tr("Your goal", "목표")) },
                    supportingText = { Text(tr("${text.length}/${ChatGoalStore.MAX_GOAL_CHARS} characters", "${text.length}/${ChatGoalStore.MAX_GOAL_CHARS}자")) },
                )
                Text(
                    tr("The first call will establish checks you can verify against every requirement. Later calls keep the goal and checks in context and focus on the next meaningful move.", "첫 호출에서 요구사항마다 확인 가능한 성공 기준을 만들어요. 이후 호출에도 목표와 기준을 넣고, 다음으로 의미 있는 행동에 집중해요."),
                    fontSize = 12.sp, color = pu.textSub,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(ChatGoal(enabled && text.isNotBlank(), text.trim())); onDismiss() }) {
                Text(tr("Save", "저장"), color = pu.accentText)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "취소"), color = pu.textSub) } },
    )
}
