package it.artlens.mobile.nodes

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MockCloudTest {
    @Test
    fun `a cloud that is not on the Internet is a mock`() {
        assertTrue("http://localhost:8100".toHttpUrl().isMockCloud)
        assertTrue("https://artlens-rome.example.ts.net:8443".toHttpUrl().isMockCloud)
        assertFalse("https://cloud.example.org".toHttpUrl().isMockCloud)
        assertFalse("https://ts.net.example.org".toHttpUrl().isMockCloud)
    }
}
