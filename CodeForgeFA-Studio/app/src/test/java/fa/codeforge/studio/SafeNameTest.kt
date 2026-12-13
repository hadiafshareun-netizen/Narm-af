package fa.codeforge.studio

import org.junit.Assert.assertEquals
import org.junit.Test

class SafeNameTest {
    @Test fun filenameSanitizationRemovesPathSeparators() {
        val input = "../my:project?.zip"
        val safe = input.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
        assertEquals("my_project_.zip", safe)
    }
}
