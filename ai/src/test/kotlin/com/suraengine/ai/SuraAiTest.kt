package com.suraengine.ai

import com.suraengine.ai.assistant.AiAssistantService
import com.suraengine.ai.generation.AiProposal
import com.suraengine.ai.generation.ProposalApplicator
import com.suraengine.ai.generation.ProposedFileWrite
import com.suraengine.ai.providers.AiProviderConfig
import com.suraengine.ai.providers.AiTaskType
import com.suraengine.core.project.ProjectManager
import com.suraengine.core.project.ProjectTemplate
import com.suraengine.core.scripting.ScriptSecurityValidator
import com.suraengine.editor.workspace.EditorWorkspace
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SuraAiTest {

    @Test
    fun testOfflineAiProposalGenerationReviewAndSafeApply() {
        val tmpRoot = Files.createTempDirectory("sura-ai-test-")
        try {
            val ws = EditorWorkspace(ProjectManager(tmpRoot))
            ws.createNewProject("AiGame", ProjectTemplate.PLATFORMER_2D)
            val service = AiAssistantService()
            val cfg = AiProviderConfig(providerId = "offline")

            val proposal = service.generateProposal(cfg, AiTaskType.GENERATE_GAME_OBJECT, "Create a patrol enemy", ws.editorScene)
            assertTrue(proposal.hasChanges)
            assertFalse(proposal.hasBlockingIssues)
            assertTrue(proposal.fileWrites.any { it.relativePath.endsWith("EnemyPatrol.java") })
            assertTrue(proposal.objectsToAdd.any { it.name == "PatrolEnemy" })

            // Before apply: scene does not contain PatrolEnemy yet
            assertNull(ws.editorScene.findByName("PatrolEnemy"))

            val applyRes = ProposalApplicator.apply(proposal, ws)
            assertTrue(applyRes.applied)
            assertNotNull(ws.editorScene.findByName("PatrolEnemy"))
            assertTrue(ws.assetDatabase!!.exists("Scripts/EnemyPatrol.java"))

            // Security check: malicious proposal must be blocked from applying
            val badCode = "public class Evil extends SuraBehaviour { public void onStart() { ProcessBuilder pb = new ProcessBuilder(); } }"
            val badProposal = AiProposal(
                title = "Unsafe",
                explanation = "Unsafe script",
                providerId = "test",
                fileWrites = listOf(ProposedFileWrite("Scripts/Evil.java", badCode, "bad", ScriptSecurityValidator.validate(badCode))),
            )
            assertTrue(badProposal.hasBlockingIssues)
            val blocked = ProposalApplicator.apply(badProposal, ws)
            assertFalse(blocked.applied)
        } finally {
            Files.walk(tmpRoot).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
