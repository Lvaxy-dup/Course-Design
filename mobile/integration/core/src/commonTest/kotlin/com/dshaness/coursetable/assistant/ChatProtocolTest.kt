package com.dshaness.coursetable.assistant

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.serialization.json.jsonPrimitive

class ChatProtocolTest {
    @Test fun phoneToolRequestAndWaitingDoneKeepExistingResearch() {
        val decoder = ChatEventDecoder()
        decoder.line("""data: {"type":"tool_request","call_id":"call-1","step_id":"step-1","name":"get_my_courses","label":"查询课表","arguments":{"week":14},"requires_confirmation":false}""")
        val request = requireNotNull(decoder.line(""))
        assertEquals("call-1", request.callId)
        assertEquals("step-1", request.stepId)
        assertEquals("get_my_courses", request.name)
        assertEquals("14", request.arguments.getValue("week").jsonPrimitive.content)
        assertFalse(request.requiresConfirmation)
        decoder.line("""data: {"type":"done","status":"waiting_tool","saved":true,"steps":[],"citations":[]}""")
        val done = requireNotNull(decoder.line(""))
        val cite = ChatCitation(id = "S1")
        val waiting = ChatMessage("same-message", "assistant", citations = listOf(cite))
            .withEvent(ChatEvent("tool_start", id = request.stepId, label = request.label))
            .withEvent(request).withEvent(done)
        assertEquals("waiting_tool", waiting.status)
        assertEquals("same-message", waiting.id)
        assertEquals(listOf(cite), waiting.citations)
        assertEquals("step-1", waiting.steps.single().id)
    }

    @Test fun heartbeatAndMultilineFrames() {
        val decoder = ChatEventDecoder()
        assertNull(decoder.line(": heartbeat"))
        assertNull(decoder.line(""))
        assertNull(decoder.line("data: {\"type\":\"delta\","))
        assertNull(decoder.line("data: \"text\":\"你好\",\"future_field\":1}"))
        assertEquals("你好", decoder.line("")?.text)
    }

    @Test fun partialFrameDoesNotBecomeAnAnswer() {
        val decoder = ChatEventDecoder()
        assertNull(decoder.line("data: {\"type\":\"delta\",\"text\":\"半条\"}"))
    }

    @Test fun toolProgressIsNotFinalAnswer() {
        val message = ChatMessage("m", "assistant").withEvent(ChatEvent("delta", text = "我先查一下"))
            .withEvent(ChatEvent("tool_start"))
            .withEvent(ChatEvent("delta", text = "正式回答"))
        assertEquals("正式回答", message.content)
    }

    @Test fun finalSnapshotReplacesDeltasAndDeduplicatesSources() {
        val cite = ChatCitation("S1", "原文")
        val message = ChatMessage("m", "assistant")
            .withEvent(ChatEvent("delta", text = "临时"))
            .withEvent(ChatEvent("citation", citation = cite))
            .withEvent(ChatEvent("citation", citation = cite))
        assertEquals(1, message.citations.size)
        val done = message.withEvent(ChatEvent("answer_final", content = "完整回答", citations = listOf(cite)))
            .withEvent(ChatEvent("done", content = "完整回答", citations = listOf(cite), status = "completed", saved = true))
        assertEquals("完整回答", done.content)
        assertEquals(listOf(cite), done.citations)
    }

    @Test fun completionKeepsPersistenceFailureAndCancellationStatus() {
        val event = handbookJson.decodeFromString<ChatEvent>("""{"type":"done","content":"部分回答","status":"cancelled","saved":false}""")
        assertFalse(event.saved!!)
        assertEquals("cancelled", ChatMessage("m", "assistant").withEvent(event).status)
    }

    @Test fun historyKeepsFractionalCursorFeedbackAndSourceEdition() {
        val conversation = handbookJson.decodeFromString<ChatConversation>("""{"id":"c","title":"历史标题","has_more":true,"messages":[{"id":"m","role":"assistant","created_at":100.1234,"feedback":1,"citations":[{"id":"S1","edition":"2026版"}],"steps":[{"type":"tool_end","id":"t","label":"读取资料","ok":true}]}]}""")
        assertEquals("历史标题", conversation.title)
        assertEquals(true, conversation.hasMore)
        assertEquals(100.1234, conversation.messages.single().createdAt)
        assertEquals(1, conversation.messages.single().feedback)
        assertEquals("2026版", conversation.messages.single().citations.single().edition)
        assertEquals(true, conversation.messages.single().steps.single().ok)
    }

    @Test fun repeatedToolFramesDoNotDuplicateAndDoneReplacesResearchSnapshot() {
        val start = ChatEvent("tool_start", id = "t", label = "查阅")
        val message = ChatMessage("m", "assistant").withEvent(start).withEvent(start)
            .withEvent(ChatEvent("tool_end", id = "t", label = "已查阅", ok = true))
        assertEquals(2, message.steps.size)
        val done = message.withEvent(ChatEvent("done", content = "回答", status = "completed",
            steps = listOf(ChatStep("tool_end", "t", "已查阅", ok = true))))
        assertEquals(1, done.steps.size)
        assertEquals("回答", done.content)
    }
}
