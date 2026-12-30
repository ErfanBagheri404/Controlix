package com.erfanbagheri.controlix.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.erfanbagheri.controlix.R
import com.erfanbagheri.controlix.data.IrCodeRepository
import com.erfanbagheri.controlix.data.ManualSafety
import com.erfanbagheri.controlix.ir.IrTransmitter
import com.erfanbagheri.controlix.tr
import com.erfanbagheri.controlix.ui.theme.PaperFaint

/**
 * Manual-first setup for fans and heaters. No code is ever transmitted on
 * entry or automatically after a "No": the user picks their remote, presses
 * "Press power" (then "Press speed" when that remote has one), and confirms
 * each transmission by hand. A device is only added once the test passes.
 */
@Composable
fun SafetySetupScreen(
    repo: IrCodeRepository,
    transmitter: IrTransmitter,
    brandId: Int,
    brandName: String,
    categoryName: String,
    onDone: (remoteId: Int, candidateCount: Int) -> Unit,
    onBack: () -> Unit,
    onMissingCode: (buttonName: String) -> Unit,
) {
    val candidates = remember(brandId) { repo.safetyRemotes(brandId) }
    if (candidates.isEmpty()) {
        SafetyEmpty(brandName, categoryName, onBack) { onMissingCode("Power") }
        return
    }
    // Only the remote choice is saveable; a test always restarts safe in the
    // power phase after rotation or process death (no unreviewed send).
    var pickedId by rememberSaveable { mutableStateOf(-1) }
    val picked = candidates.firstOrNull { it.remoteId == pickedId }
    if (picked == null) {
        SafetyPicker(
            brandName = brandName,
            categoryName = categoryName,
            candidates = candidates,
            onPick = { pickedId = it.remoteId },
            onBack = onBack,
            onMissingCode = { onMissingCode("Power") },
        )
    } else {
        SafetyTest(
            remote = picked,
            brandName = brandName,
            categoryName = categoryName,
            transmitter = transmitter,
            onDone = { onDone(picked.remoteId, 1) },
            onBack = { pickedId = -1 },
            onMissingCode = onMissingCode,
        )
    }
}

@Composable
private fun SafetyPicker(
    brandName: String,
    categoryName: String,
    candidates: List<IrCodeRepository.SafetyRemote>,
    onPick: (IrCodeRepository.SafetyRemote) -> Unit,
    onBack: () -> Unit,
    onMissingCode: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().applyTopInset().navigationBarsPadding().padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        BackRow(onBack)
        Spacer(Modifier.height(16.dp))
        Text(tr(R.string.safety_pick), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "$brandName · $categoryName",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            tr(R.string.safety_pick_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(candidates, key = { it.remoteId }) { remote ->
                SafetyRemoteTile(remote) { onPick(remote) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            tr(R.string.ritual_missing_code),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .pressable(onMissingCode)
                .padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun SafetyRemoteTile(
    remote: IrCodeRepository.SafetyRemote,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .bgTile(14.dp)
            .pressable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                remote.label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (remote.fileName.isNotBlank() && remote.fileName != remote.label) {
                Spacer(Modifier.height(4.dp))
                Text(
                    remote.fileName,
                    style = MaterialTheme.typography.labelSmall,
                    color = PaperFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        ActionIconView(
            ActionIcon.ChevronRight,
            20.dp,
            MaterialTheme.colorScheme.onSurfaceVariant,
            autoMirror = true,
        )
    }
}

@Composable
private fun SafetyTest(
    remote: IrCodeRepository.SafetyRemote,
    brandName: String,
    categoryName: String,
    transmitter: IrTransmitter,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onMissingCode: (buttonName: String) -> Unit,
) {
    var stage by rememberSaveable(remote.remoteId) { mutableStateOf("power") }
    val isSpeed = stage == "speed"
    val initialMessage = when {
        !transmitter.hasIrEmitter() -> tr(R.string.setup_no_ir)
        isSpeed -> tr(R.string.safety_speed_ready)
        else -> tr(R.string.safety_no_auto)
    }
    // Re-created on phase change: every new test starts with confirmation
    // disabled until the user explicitly presses its button.
    var transmission by remember(remote.remoteId, stage) {
        mutableStateOf(SetupTransmission(false, initialMessage))
    }

    fun send(button: IrCodeRepository.Button) {
        val result = transmitter.transmitButtonResult(button.carrierHz, button.pattern)
        transmission = SetupTransmission.afterSend(result)
    }

    fun answerPower(accepted: Boolean) {
        if (!transmission.canConfirm) return
        if (!accepted) {
            transmission = SetupTransmission(false, tr(R.string.safety_try_other))
            return
        }
        when (ManualSafety.nextStage(remote.speed != null)) {
            ManualSafety.Stage.Speed -> stage = "speed"
            ManualSafety.Stage.Done -> onDone()
        }
    }

    fun answerSpeed(accepted: Boolean) {
        if (!transmission.canConfirm) return
        if (accepted) onDone()
        else transmission = SetupTransmission(false, tr(R.string.safety_speed_no))
    }

    Column(
        Modifier.fillMaxSize().applyTopInset().navigationBarsPadding().padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        BackRow(onBack)
        Spacer(Modifier.height(16.dp))
        Text(tr(R.string.safety_point), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "${remote.label} · $brandName · $categoryName",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            SetupTransmission.display(transmission),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            BigPressButton(
                label = if (isSpeed) tr(R.string.safety_press_speed) else tr(R.string.safety_press_power),
                icon = if (isSpeed) ActionIcon.Gauge else ActionIcon.Power,
            ) {
                val button = if (isSpeed) remote.speed else remote.power
                if (button != null) send(button)
            }
        }
        Text(
            tr(R.string.ritual_missing_button),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .pressable { onMissingCode(if (isSpeed) "Speed" else "Power") }
                .padding(bottom = 12.dp),
        )
        Text(
            tr(if (isSpeed) R.string.safety_q_speed else R.string.safety_q_power),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(bottom = 28.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnswerChip(
                icon = ActionIcon.Cross,
                label = tr(R.string.ritual_no),
                enabled = transmission.canConfirm,
                feedback = Feedback::deny,
            ) { if (isSpeed) answerSpeed(false) else answerPower(false) }
            Spacer(Modifier.width(20.dp))
            AnswerChip(
                icon = ActionIcon.Check,
                label = tr(R.string.ritual_yes),
                enabled = transmission.canConfirm,
                feedback = Feedback::confirm,
            ) { if (isSpeed) answerSpeed(true) else answerPower(true) }
        }
    }
}

@Composable
private fun SafetyEmpty(
    brandName: String,
    categoryName: String,
    onBack: () -> Unit,
    onMissingCode: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().applyTopInset().navigationBarsPadding().padding(24.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        BackRow(onBack)
        Spacer(Modifier.height(32.dp))
        Text(tr(R.string.ritual_nothing), style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            tr(R.string.safety_empty, brandName, categoryName),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            tr(R.string.ritual_missing_code),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.pressable(onMissingCode).padding(vertical = 12.dp),
        )
    }
}
