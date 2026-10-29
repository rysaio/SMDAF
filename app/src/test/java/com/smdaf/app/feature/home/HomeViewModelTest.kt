package com.smdaf.app.feature.home

import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `logged in account refreshes following feed`() = runTest {
        val feed = MutableStateFlow(FollowingState(videos = listOf(video("BV1A"))))
        var refreshCalls = 0
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertEquals(1, refreshCalls)
        assertTrue(viewModel.state.value.loggedIn)
        assertEquals("测试用户", viewModel.state.value.accountName)
        assertEquals("BV1A", viewModel.state.value.videos.single().bvid)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `anonymous account does not refresh following feed`() = runTest {
        var refreshCalls = 0
        var clearCalls = 0
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = false) },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = { clearCalls += 1 },
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertEquals(0, refreshCalls)
        assertEquals(1, clearCalls)
        assertFalse(viewModel.state.value.loggedIn)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `session clear immediately resets home state`() = runTest {
        val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1A"))),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = sessionCleared,
        )
        advanceUntilIdle()

        sessionCleared.emit(Unit)
        advanceUntilIdle()
        feed.value = FollowingState(videos = listOf(video("BV1STALE")))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loggedIn)
        assertEquals("", viewModel.state.value.accountName)
        assertTrue(viewModel.state.value.videos.isEmpty())
    }

    @Test
    fun `account result finishing after session clear cannot restore login`() = runTest {
        val sessionCleared = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val account = CompletableDeferred<NavData>()
        val viewModel = HomeViewModel(
            readAccount = { account.await() },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = sessionCleared,
        )
        runCurrent()

        sessionCleared.emit(Unit)
        advanceUntilIdle()
        account.complete(NavData(isLogin = true, uname = "旧账号"))
        advanceUntilIdle()

        assertFalse(viewModel.state.value.loggedIn)
        assertEquals("", viewModel.state.value.accountName)
    }

    @Test
    fun `refresh while account check is running does not overlap`() = runTest {
        val account = CompletableDeferred<NavData>()
        var accountCalls = 0
        var refreshCalls = 0
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                account.await()
            },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = { refreshCalls += 1 },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        runCurrent()

        viewModel.refresh()
        runCurrent()
        assertEquals(1, accountCalls)

        account.complete(NavData(isLogin = true, uname = "测试用户"))
        advanceUntilIdle()

        assertEquals(1, accountCalls)
        assertEquals(1, refreshCalls)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `failed account refresh keeps existing videos`() = runTest {
        var accountCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1KEEP"))),
        )
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                if (accountCalls == 1) NavData(isLogin = true, uname = "测试用户")
                else throw IOException("账号检查失败")
            },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("BV1KEEP", viewModel.state.value.videos.single().bvid)
        assertEquals("账号检查失败", viewModel.state.value.error)
        assertTrue(viewModel.state.value.loggedIn)
        assertFalse(viewModel.state.value.checkingAccount)
    }

    @Test
    fun `failed following refresh keeps existing videos`() = runTest {
        var refreshCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1KEEP"))),
        )
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = feed,
            refreshFollowing = {
                refreshCalls += 1
                if (refreshCalls == 2) {
                    feed.value = feed.value.copy(
                        loading = false,
                        error = "关注更新服务不可用",
                    )
                }
            },
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()

        viewModel.refresh()
        advanceUntilIdle()

        assertEquals("BV1KEEP", viewModel.state.value.videos.single().bvid)
        assertEquals("关注更新服务不可用", viewModel.state.value.error)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `empty following feed is a logged in empty state`() = runTest {
        val viewModel = HomeViewModel(
            readAccount = { NavData(isLogin = true, uname = "测试用户") },
            followingState = MutableStateFlow(FollowingState()),
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )

        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertTrue(viewModel.state.value.videos.isEmpty())
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.checkingAccount)
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `account check can recover after failure`() = runTest {
        var accountCalls = 0
        val feed = MutableStateFlow(
            FollowingState(videos = listOf(video("BV1RETRY"))),
        )
        val viewModel = HomeViewModel(
            readAccount = {
                accountCalls += 1
                if (accountCalls == 1) throw IOException("账号检查失败")
                NavData(isLogin = true, uname = "测试用户")
            },
            followingState = feed,
            refreshFollowing = {},
            clearFollowing = {},
            sessionCleared = MutableSharedFlow(),
        )
        advanceUntilIdle()
        assertEquals("账号检查失败", viewModel.state.value.error)

        viewModel.refresh()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertEquals("BV1RETRY", viewModel.state.value.videos.single().bvid)
        assertNull(viewModel.state.value.error)
    }

    private fun video(bvid: String) = SubscriptionVideo(
        bvid = bvid,
        title = "测试视频",
        creatorName = "作者",
        creatorId = 1,
        coverUrl = "",
        publishedAtEpochSeconds = 0,
        durationText = "01:00",
    )
}
