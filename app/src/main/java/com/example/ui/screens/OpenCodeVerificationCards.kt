package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opencode.DeviceVerificationStatus
import com.example.opencode.OpenCodeRuntimeState
import com.example.ui.theme.LocalRiceTokens

@Composable
internal fun OpenCodeVerificationSuiteCard(
    state: OpenCodeRuntimeState,
    verificationReportText: String,
    onRunDeviceTest: (String) -> Unit,
    onRunAllDeviceTests: () -> Unit,
    onToggleChecklist: (String, Boolean) -> Unit,
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val clipboard = LocalClipboardManager.current

    val passCount = state.deviceTests.count { it.status == DeviceVerificationStatus.PASS }
    val failCount = state.deviceTests.count { it.status == DeviceVerificationStatus.FAIL }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surface)
            .border(1.dp, tokens.border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "LIVE DEVICE VERIFICATION WORKFLOW ($passCount/${state.deviceTests.size} PASS)",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.accent
                )
                Text(
                    text = "Executes real HTTP/SSE calls & file checks against active server. Never mocked. Fail=$failCount.",
                    fontFamily = tokens.uiFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(verificationReportText))
                    onNotify("Copied sanitized Phase 1C.2 report")
                },
                modifier = Modifier.testTag("copy_opencode_report_button")
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.accent)
                Spacer(Modifier.width(4.dp))
                Text("Report", fontFamily = tokens.codeFont, fontSize = 11.sp, color = tokens.accent)
            }
        }

        Button(
            onClick = onRunAllDeviceTests,
            enabled = !state.isRunningVerificationSuite,
            shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = tokens.statusGreen, contentColor = tokens.background),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("run_all_opencode_device_tests_button")
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (state.isRunningVerificationSuite) "Running Live Device Tests..." else "Run All 8 Live Device Tests",
                fontFamily = tokens.codeFont,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        state.deviceTests.forEach { test ->
            val badgeColor = when (test.status) {
                DeviceVerificationStatus.PASS -> tokens.statusGreen
                DeviceVerificationStatus.FAIL -> tokens.statusRed
                DeviceVerificationStatus.UNSUPPORTED,
                DeviceVerificationStatus.RUNNING -> tokens.statusAmber
                DeviceVerificationStatus.NOT_RUN -> tokens.textMuted
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surfaceAlt)
                    .border(1.dp, badgeColor.copy(alpha = 0.45f), shape)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = test.title,
                        fontFamily = tokens.codeFont,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = test.status.label,
                            fontFamily = tokens.codeFont,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = { onRunDeviceTest(test.id) },
                        enabled = !state.isRunningVerificationSuite,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("run_test_${test.id}")
                    ) {
                        Text("Run", fontFamily = tokens.codeFont, fontSize = 10.sp, color = tokens.accent)
                    }
                }
                Text(
                    text = test.description,
                    fontFamily = tokens.uiFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
                if (test.status != DeviceVerificationStatus.NOT_RUN) {
                    Text(
                        text = "ver=${test.runtimeVersion} · route=${test.apiRoute} · http=${test.httpStatus ?: "n/a"} · session=${test.sessionId ?: "none"} · ${test.durationMs}ms",
                        fontFamily = tokens.codeFont,
                        fontSize = 10.sp,
                        color = tokens.secondaryAccent
                    )
                    if (test.sanitizedResponse.isNotBlank()) {
                        Text(
                            text = "resp: ${test.sanitizedResponse}",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            color = tokens.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (test.relevantEvents.isNotEmpty()) {
                        Text(
                            text = "events: ${test.relevantEvents.joinToString(" | ")}",
                            fontFamily = tokens.codeFont,
                            fontSize = 9.5.sp,
                            color = tokens.textMuted
                        )
                    }
                    test.fileOperationResult?.let { fileRes ->
                        Text(
                            text = "file: $fileRes",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            color = tokens.statusGreen
                        )
                    }
                    test.errorDetail?.let { err ->
                        Text(
                            text = "detail: $err",
                            fontFamily = tokens.codeFont,
                            fontSize = 10.sp,
                            color = badgeColor
                        )
                    }
                }
            }
        }

        // Manual / Auto-evidence 10-point signoff list
        val verifiedCount = state.deviceChecklist.count { it.verifiedOnDevice }
        Text(
            text = "PHASE 1C.2 SIGN-OFF CHECKLIST ($verifiedCount/${state.deviceChecklist.size})",
            fontFamily = tokens.codeFont,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.secondaryAccent,
            modifier = Modifier.padding(top = 4.dp)
        )
        state.deviceChecklist.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(tokens.surfaceAlt)
                    .clickable { onToggleChecklist(item.id, !item.verifiedOnDevice) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (item.verifiedOnDevice) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                    contentDescription = item.title,
                    tint = if (item.verifiedOnDevice) tokens.statusGreen else tokens.textMuted,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        fontFamily = tokens.codeFont,
                        fontSize = 10.5.sp,
                        color = if (item.verifiedOnDevice) tokens.statusGreen else tokens.textPrimary
                    )
                    Text(
                        text = item.evidence,
                        fontFamily = tokens.codeFont,
                        fontSize = 9.5.sp,
                        color = tokens.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun OpenCodeProviderPreservationCard(
    state: OpenCodeRuntimeState,
    onNotify: (String) -> Unit
) {
    val tokens = LocalRiceTokens.current
    val shape = RoundedCornerShape(tokens.cornerRadius)
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.surface)
            .border(1.dp, tokens.border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PROVIDER PRESERVATION & PHASE 2 PREP (${state.providerMigrationMatrix.size})",
                    fontFamily = tokens.codeFont,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.secondaryAccent
                )
                Text(
                    text = "Existing zero-key & BYOK configs stay untouched in Legacy Engine; sanitized opencode.json uses {env:...} only.",
                    fontFamily = tokens.uiFont,
                    fontSize = 10.5.sp,
                    color = tokens.textMuted
                )
            }
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(state.sanitizedOpenCodeConfigJson))
                    onNotify("Copied sanitized opencode.json ({env:...} placeholders, 0 secrets)")
                },
                modifier = Modifier.testTag("copy_sanitized_opencode_json_button")
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.accent)
                Spacer(Modifier.width(4.dp))
                Text("opencode.json", fontFamily = tokens.codeFont, fontSize = 10.5.sp, color = tokens.accent)
            }
        }

        state.providerMigrationMatrix.forEach { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tokens.surfaceAlt)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "${item.name} (${item.category}) -> ${item.mappedOpenCodeId}",
                    fontFamily = tokens.codeFont,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (item.zeroKeyPreserved) tokens.statusGreen else tokens.textPrimary
                )
                Text(
                    text = item.statusNote,
                    fontFamily = tokens.uiFont,
                    fontSize = 10.sp,
                    color = tokens.textMuted
                )
            }
        }
    }
}
