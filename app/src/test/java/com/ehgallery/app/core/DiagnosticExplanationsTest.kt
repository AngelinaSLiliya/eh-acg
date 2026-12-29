package com.ehgallery.app.core

import com.ehgallery.app.data.model.DiagnosticIssue
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticExplanationsTest {
    @Test
    fun everyIssueHasSiteMeaningAndSolutions() {
        DiagnosticIssue.entries.forEach { issue ->
            val advice = DiagnosticExplanations.site(issue)
            assertTrue("empty site meaning for $issue", advice.meaning.isNotBlank())
            assertTrue("no site solutions for $issue", advice.solutions.isNotEmpty())
            assertTrue("blank site solution for $issue", advice.solutions.all { it.isNotBlank() })
        }
    }

    @Test
    fun everyIssueHasCoverMeaningAndSolutions() {
        DiagnosticIssue.entries.forEach { issue ->
            val advice = DiagnosticExplanations.cover(issue)
            assertTrue("empty cover meaning for $issue", advice.meaning.isNotBlank())
            assertTrue("no cover solutions for $issue", advice.solutions.isNotEmpty())
            assertTrue("blank cover solution for $issue", advice.solutions.all { it.isNotBlank() })
        }
    }

    @Test
    fun rateLimitAdviceExplainsThrottlingAndWhatToDo() {
        val advice = DiagnosticExplanations.site(DiagnosticIssue.RATE_LIMITED_PAGE)
        assertTrue(advice.meaning.contains("限流"))
        assertTrue(advice.solutions.any { it.contains("等") })
        assertTrue(advice.solutions.any { it.contains("换") })
    }
}

