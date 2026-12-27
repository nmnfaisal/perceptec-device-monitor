package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.protocol.FrameSplitter
import kotlin.test.Test
import kotlin.test.assertEquals

class FrameSplitterTest {

    @Test
    fun `partial chunk is buffered, no lines emitted`() {
        val splitter = FrameSplitter()
        assertEquals(emptyList(), splitter.feed("partial"))
    }

    @Test
    fun `completing a partial line emits one line`() {
        val splitter = FrameSplitter()
        splitter.feed("hel")
        assertEquals(listOf("hello"), splitter.feed("lo\n"))
    }

    @Test
    fun `multi-line chunk emits all complete lines`() {
        val splitter = FrameSplitter()
        assertEquals(listOf("line1", "line2", "line3"), splitter.feed("line1\nline2\nline3\n"))
    }

    @Test
    fun `multi-line chunk with trailing partial buffers remainder`() {
        val splitter = FrameSplitter()
        assertEquals(listOf("line1", "line2"), splitter.feed("line1\nline2\npar"))
        assertEquals(listOf("partial"), splitter.feed("tial\n"))
    }

    @Test
    fun `empty feed returns empty`() {
        val splitter = FrameSplitter()
        assertEquals(emptyList(), splitter.feed(""))
    }

    @Test
    fun `consecutive feeds accumulate buffer`() {
        val splitter = FrameSplitter()
        splitter.feed("a")
        splitter.feed("b")
        splitter.feed("c")
        assertEquals(listOf("abc"), splitter.feed("\n"))
    }

    @Test
    fun `single newline emits empty line`() {
        val splitter = FrameSplitter()
        assertEquals(listOf(""), splitter.feed("\n"))
    }
}
