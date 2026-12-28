package icdf.sndc.ims.ui.assets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.data.remote.ReviewStatus
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.NavLocation
import icdf.sndc.ims.ui.navigation.label

@Composable
fun AssetDetailScreen(
    viewModel: AssetDetailViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    /** 資產已刪除或已撤回報銷，返回清單。 */
    onClosed: () -> Unit,
    /** 室內導引到資產的存放辦公室（site|floor|room）。 */
    onGuide: (siteCode: String, floor: String, roomCode: String, roomName: String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // 每次進入（包含修改後返回）都重新讀取
    LaunchedEffect(Unit) { viewModel.load() }
    LaunchedEffect(state.closed) { if (state.closed) onClosed() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack) { Text(tr("← 返回清單", "← Back to list")) }
        val asset = state.asset
        when {
            state.loading && asset == null -> CircularProgressIndicator()
            asset == null -> {
                Text(state.error ?: tr("找不到此資產。", "Asset not found."), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::load) { Text(tr("重試", "Retry")) }
            }
            else -> {
                Text(asset.itemName, style = MaterialTheme.typography.headlineSmall)
                if (state.error != null) Text(state.error!!, color = MaterialTheme.colorScheme.error)
                HorizontalDivider()
                InfoRow(tr("審核狀態", "Review status"), AssetFormat.reviewLabel(asset.reviewStatus) +
                    if (asset.split) tr("（部分數量）", " (partial quantity)") else "")
                Field.ALL.forEach { spec ->
                    // 免登入檢視看不到單價與保管人（後端也不會回傳）
                    if (!viewModel.isAdmin && (spec.key == Field.UNIT_PRICE || spec.key == Field.CUSTODIAN)) return@forEach
                    val value = Field.valueOf(asset, spec.key)
                    InfoRow(spec.label, if (spec.kind == FieldKind.YES_NO) Field.yesNo(value) else value)
                }
                asset.expectedExpiryDate?.let {
                    InfoRow(tr("預計到期日", "Expires"), when (asset.expiryStatus) {
                        "EXPIRED" -> tr("$it（已過使用年限）", "$it (past useful life)")
                        "EXPIRING_SOON" -> tr("$it（90 天內到期）", "$it (within 90 days)")
                        else -> it
                    })
                }
                InfoRow(tr("存放位置", "Stored in"), asset.office?.label() ?: tr("尚未存放", "Not stored yet"))
                HorizontalDivider()
                PhotoSection(
                    photos = state.photos, canEdit = viewModel.isAdmin, busy = state.photoBusy,
                    onAdd = { viewModel.addPhotos(it) }, onRemove = { viewModel.removePhoto(it) },
                )
                HorizontalDivider()
                // 室內導引：從 1F 大門導引到資產的存放辦公室
                var guideMessage by remember(asset.id) { mutableStateOf<String?>(null) }
                Button(
                    onClick = {
                        val office = asset.office
                        guideMessage = when {
                            office == null -> tr("此資產尚未存放辦公室", "This asset has not been stored in an office yet")
                            NavLocation.fromId(office.siteCode)?.hasFloorPlan != true -> tr("此地點尚無室內地圖", "No indoor map for this location yet")
                            else -> { onGuide(office.siteCode, office.floor, office.roomCode, office.name.orEmpty()); null }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(tr("導引", "Guide me"))
                }
                guideMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (viewModel.isAdmin) {
                    AdminActions(asset, onEdit, viewModel::askDelete, viewModel::askWithdraw)
                }
                if (state.confirmWithdraw) {
                    WithdrawDialog(asset, state.withdrawing, onConfirm = viewModel::withdraw, onDismiss = viewModel::dismissWithdraw)
                }
                if (state.confirmDelete) {
                    DeleteConfirmDialog(asset, state.deleting, onConfirm = viewModel::delete, onDismiss = viewModel::dismissDelete)
                }
            }
        }
    }
}

/** 依審核狀態顯示可以做的事：「新增」才能直接刪除，其他要走報銷；已報銷的只能撤回。 */
@Composable
private fun AdminActions(asset: AssetDto, onEdit: () -> Unit, onDelete: () -> Unit, onWithdraw: () -> Unit) {
    if (asset.reviewStatus == ReviewStatus.DISPOSED) {
        OutlinedButton(onClick = onWithdraw) { Text(tr("撤回報銷", "Withdraw write-off")) }
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onEdit) { Text(tr("修改", "Edit")) }
        if (asset.reviewStatus == ReviewStatus.NEW) {
            OutlinedButton(
                onClick = onDelete,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(tr("刪除", "Delete")) }
        }
    }
    if (asset.reviewStatus != ReviewStatus.NEW) {
        Text(
            tr("要移除這筆資產，請在清單勾選後選「報銷」。", "To remove this asset, select it in the list and choose Write off."),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun WithdrawDialog(asset: AssetDto, busy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("撤回報銷？", "Withdraw the write-off?")) },
        text = {
            Text(
                if (asset.split) tr("這 ${asset.quantity} 個會併回原本的「${asset.itemName}」（編號 ${asset.assetCode}）。", "These ${asset.quantity} item(s) go back into \"${asset.itemName}\" (code ${asset.assetCode}).")
                else tr("「${asset.itemName}」會恢復成報銷前的狀態。", "\"${asset.itemName}\" returns to its status before the write-off."),
            )
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = !busy) { Text(if (busy) tr("處理中…", "Working…") else tr("撤回報銷", "Withdraw")) } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(tr("取消", "Cancel")) } },
    )
}

@Composable
private fun InfoRow(label: String, value: String?) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(120.dp))
        Text(value?.takeIf { it.isNotBlank() } ?: "—", style = MaterialTheme.typography.bodyLarge)
    }
}
