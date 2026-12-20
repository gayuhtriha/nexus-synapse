package id.gayuh.nexus.synapse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun SynapseBottomToolsAndComposer(
    backdrop: SynapseOpticalBackdropState?,
    pal: SynapseSurfacePalette,
    showPlusSheet: Boolean,
    onTogglePlusSheet: () -> Unit,
    onClosePlusSheet: () -> Unit,
    requestPdfR2: Boolean,
    onToggleRequestPdfR2: () -> Unit,
    isCopyingAttachment: Boolean,
    onCancelAttachmentUpload: () -> Unit,
    pendingAttachment: SynapseAttachment?,
    onClearPendingAttachment: () -> Unit,
    liveComposerLinks: List<DetectedLinkUi>,
    input: String,
    onInputChange: (String) -> Unit,
    incognito: Boolean,
    onToggleIncognito: () -> Unit,
    voiceState: String,
    isSending: Boolean,
    onPickImage: () -> Unit,
    onPickAnyFile: () -> Unit,
    onPickDocument: () -> Unit = onPickAnyFile,
    onOpenConstellation: () -> Unit,
    onStartListening: () -> Unit,
    onSendCurrentInput: () -> Unit,
    onLaunchLiveVoiceStage: () -> Unit
) {
    if (showPlusSheet) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .floatingOpticalGlass(
                    backdrop = backdrop,
                    pal = pal,
                    shape = RoundedCornerShape(20.dp)
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ComposerToolTile(
                    modifier = Modifier.weight(1f),
                    pal = pal,
                    label = "Gambar / Foto",
                    active = false,
                    onClick = onPickImage
                )
                ComposerToolTile(
                    modifier = Modifier.weight(1f),
                    pal = pal,
                    label = "Berkas / Kode",
                    active = false,
                    onClick = onPickAnyFile
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ComposerToolTile(
                    modifier = Modifier.weight(1f),
                    pal = pal,
                    label = if (requestPdfR2) "Laporan PDF: Aktif" else "Laporan PDF: Nonaktif",
                    active = requestPdfR2,
                    onClick = onToggleRequestPdfR2
                )
                ComposerToolTile(
                    modifier = Modifier.weight(1f),
                    pal = pal,
                    label = "Peta Konstelasi",
                    active = false,
                    onClick = {
                        onClosePlusSheet()
                        onOpenConstellation()
                    }
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .floatingOpticalGlass(
                backdrop = backdrop,
                pal = pal,
                shape = RoundedCornerShape(24.dp)
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isCopyingAttachment) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Menyiapkan lampiran ke Brankas R2...",
                    color = pal.ink2,
                    style = SynapseTypeTokens.Label
                )
                Text(
                    text = "Batal",
                    color = pal.danger,
                    style = SynapseTypeTokens.LabelStrong,
                    modifier = Modifier.clickable { onCancelAttachmentUpload() }
                )
            }
        } else if (pendingAttachment != null) {
            val badgeLabel = pendingAttachment.fileTypeBadge.ifBlank {
                SynapseDocumentExtractor.resolveBadge(pendingAttachment.displayName, null)
            }
            val sizeLabel = if (pendingAttachment.sizeBytes > 0L) {
                SynapseDocumentExtractor.formatSizeHuman(pendingAttachment.sizeBytes)
            } else ""
            val metaLine = buildString {
                if (sizeLabel.isNotBlank()) append(sizeLabel)
                if (pendingAttachment.isTruncated) {
                    if (isNotEmpty()) append(" · ")
                    append("dipotong otomatis")
                }
                if (!pendingAttachment.r2Key.isNullOrBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("R2")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(pal.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        color = pal.accent,
                        style = SynapseTypeTokens.MetaStrong
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pendingAttachment.displayName,
                        color = pal.ink1,
                        style = SynapseTypeTokens.LabelStrong,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (metaLine.isNotBlank()) {
                        Text(
                            text = metaLine,
                            color = pal.ink2,
                            style = SynapseTypeTokens.Meta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onClearPendingAttachment() },
                    contentAlignment = Alignment.Center
                ) {
                    SynapseVectorIcon(glyph = SynapseGlyph.CLOSE, tint = pal.ink2, size = 16.dp)
                }
            }
        }

        if (liveComposerLinks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .calmWellSurface(pal = pal, shape = RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SynapseVectorIcon(glyph = SynapseGlyph.LINK_GLOBE, tint = pal.accent, size = 16.dp)
                Text(
                    text = "Siap membaca ${liveComposerLinks.first().label}",
                    color = pal.ink1,
                    style = SynapseTypeTokens.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
        ) {
            if (input.isEmpty()) {
                Text(
                    text = "Tulis pesan atau tempel tautan...",
                    color = pal.inkMuted,
                    style = SynapseTypeTokens.Body
                )
            }
            BasicTextField(
                value = input,
                onValueChange = onInputChange,
                textStyle = SynapseTypeTokens.Body.copy(color = pal.ink1),
                cursorBrush = SolidColor(pal.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSendCurrentInput() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 28.dp, max = 128.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(SynapseSpaceTokens.minTouch)
                        .clip(CircleShape)
                        .background(pal.bgSubtle)
                        .clickable { onTogglePlusSheet() },
                    contentAlignment = Alignment.Center
                ) {
                    SynapseVectorIcon(
                        glyph = if (showPlusSheet) SynapseGlyph.CLOSE else SynapseGlyph.PLUS,
                        tint = pal.ink1,
                        size = 20.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(SynapseSpaceTokens.minTouch)
                        .clip(CircleShape)
                        .background(pal.bgSubtle)
                        .clickable { onPickDocument() },
                    contentAlignment = Alignment.Center
                ) {
                    SynapseVectorIcon(
                        glyph = SynapseGlyph.PAPERCLIP,
                        tint = pal.ink1,
                        size = 18.dp
                    )
                }

                val memTint = if (incognito) pal.amber else pal.ink2
                val memBg = if (incognito) pal.amber.copy(alpha = 0.14f) else pal.bgSubtle
                Row(
                    modifier = Modifier
                        .height(SynapseSpaceTokens.minTouch)
                        .clip(CircleShape)
                        .background(memBg)
                        .clickable { onToggleIncognito() }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SynapseVectorIcon(
                        glyph = if (incognito) SynapseGlyph.SHIELD_INCOG else SynapseGlyph.SHIELD_MEM,
                        tint = memTint,
                        size = 16.dp
                    )
                    Text(
                        text = if (incognito) "Incognito" else "Memori",
                        color = memTint,
                        style = SynapseTypeTokens.MetaStrong
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isListening = voiceState == "LISTENING"
                Box(
                    modifier = Modifier
                        .size(SynapseSpaceTokens.minTouch)
                        .clip(CircleShape)
                        .background(if (isListening) pal.accent.copy(alpha = 0.16f) else pal.bgSubtle)
                        .clickable { onStartListening() },
                    contentAlignment = Alignment.Center
                ) {
                    SynapseVectorIcon(
                        glyph = SynapseGlyph.MIC,
                        tint = if (isListening) pal.accent else pal.ink1,
                        size = 20.dp
                    )
                }

                if (input.isNotBlank() || pendingAttachment != null) {
                    Box(
                        modifier = Modifier
                            .size(SynapseSpaceTokens.minTouch)
                            .clip(CircleShape)
                            .background(pal.accent)
                            .clickable(enabled = !isSending && !isCopyingAttachment) {
                                onSendCurrentInput()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        SynapseVectorIcon(
                            glyph = SynapseGlyph.SEND_UP,
                            tint = pal.onAccent,
                            size = 20.dp
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .height(SynapseSpaceTokens.minTouch)
                            .clip(CircleShape)
                            .background(pal.bgSubtle)
                            .border(1.dp, pal.borderCol, CircleShape)
                            .clickable { onLaunchLiveVoiceStage() }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SynapseVectorIcon(
                            glyph = SynapseGlyph.WAVEFORM,
                            tint = pal.accent,
                            size = 18.dp
                        )
                        Text(
                            text = "Live",
                            color = pal.ink1,
                            style = SynapseTypeTokens.LabelStrong
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerToolTile(
    modifier: Modifier = Modifier,
    pal: SynapseSurfacePalette,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(SynapseSpaceTokens.minTouch)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) pal.accent.copy(alpha = 0.14f) else pal.bgSubtle)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (active) pal.accent else pal.ink1,
            style = if (active) SynapseTypeTokens.LabelStrong else SynapseTypeTokens.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
