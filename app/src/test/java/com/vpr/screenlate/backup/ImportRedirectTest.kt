package com.vpr.screenlate.backup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ImportRedirectTest {
    @Test
    fun `opens the original document before clearing the source error`() {
        val selected = Any()
        val events = mutableListOf<String>()

        redirectImport(selected, { document ->
            assertThat(document).isSameInstanceAs(selected)
            events += "open"
            true
        }) {
            events += "clear and scroll"
        }

        assertThat(events).containsExactly("open", "clear and scroll").inOrder()
    }

    @Test
    fun `keeps the original error available when the destination is busy`() {
        var sourceCleared = false
        redirectImport("selected document", { false }) { sourceCleared = true }
        assertThat(sourceCleared).isFalse()
    }
}
