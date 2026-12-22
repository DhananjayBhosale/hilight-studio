package com.hilight.studio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Setup's remembered-chat count: one chat must not read "1 chats". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class ChatsRememberedPluralTest {
    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun remembered(n: Int) = resources.getQuantityString(R.plurals.setup_chats_remembered, n, n)

    @Test
    fun oneChatIsSingular() = assertEquals("1 chat remembered on this device.", remembered(1))

    @Test
    fun manyChatsArePlural() = assertEquals("5 chats remembered on this device.", remembered(5))
}
