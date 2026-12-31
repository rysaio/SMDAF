package com.smdaf.app.feature.update

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

private val LocalAppUpdate = staticCompositionLocalOf<AppUpdateViewModel?> { null }

/** 暴露给外层设置页的主动检查句柄，保持 `:feature:settings` 与 `:feature:update` 解耦。 */
class AppUpdateController internal constructor(
    private val updater: AppUpdateViewModel,
) {
    val isChecking: Boolean get() = updater.checking

    fun checkManually(
        channel: UpdateChannel,
        onResult: (ManualUpdateCheckResult) -> Unit,
    ) {
        updater.checkManually(channel = channel, onResult = onResult)
    }
}

/** 更新宿主：持有更新状态并渲染更新弹窗，在应用根组合挂载一次；启动获取持久化渠道后检查一次更新。 */
@Composable
fun AppUpdateHost(
    currentVersion: String,
    updateChannelFlow: Flow<UpdateChannel>,
    content: @Composable () -> Unit,
) {
    val application = LocalContext.current.applicationContext as Application
    val factory = remember(application, currentVersion) {
        viewModelFactory { initializer { AppUpdateViewModel(application, currentVersion) } }
    }
    val updater: AppUpdateViewModel = viewModel(factory = factory)
    LaunchedEffect(updater, updateChannelFlow) {
        updateChannelFlow.distinctUntilChanged().collect { channel ->
            updater.onChannelObserved(channel)
        }
    }
    CompositionLocalProvider(LocalAppUpdate provides updater) {
        content()
        AppUpdatePrompt(updater, currentVersion)
    }
}

/** 获取当前更新宿主的主动检查控制器，供设置 → 关于页调用。 */
@Composable
fun rememberAppUpdateController(): AppUpdateController? {
    val updater = LocalAppUpdate.current ?: return null
    return remember(updater) { AppUpdateController(updater) }
}

/** 首页搜索按钮旁的更新入口；发现新版本且未跳过时以动画呈现。 */
@Composable
fun AppUpdateButton(modifier: Modifier = Modifier) {
    val updater = LocalAppUpdate.current
    val visible = updater?.hasUpdate == true
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220, easing = FastOutSlowInEasing)) +
            scaleIn(initialScale = 0.72f, animationSpec = tween(220, easing = FastOutSlowInEasing)) +
            expandHorizontally(tween(200, easing = FastOutSlowInEasing)),
        exit = fadeOut(tween(160)) +
            scaleOut(targetScale = 0.72f, animationSpec = tween(160)) +
            shrinkHorizontally(tween(160)),
    ) {
        IconButton(
            onClick = { updater?.openDialog() },
            modifier = modifier.size(40.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.Update,
                contentDescription = stringResource(R.string.app_update_entry),
                tint = LocalContentColor.current,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
