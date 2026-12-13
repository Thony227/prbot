package com.thony.prbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TasksTest {
    @Test
    fun pausedTimeDoesNotAdvanceTheExecutionClock() {
        assertEquals(1100L, PauseClock.now(5000L, true, 1100L, 0L))
        assertEquals(1100L, PauseClock.now(5000L, false, 0L, 3900L))
        assertEquals(1200L, PauseClock.now(5100L, false, 0L, 3900L))
        assertEquals(3900L, PauseClock.totalAfterResume(0L, 5000L, 1100L))
    }

    @Test
    fun detectsSupportedInstagramTaskTypes() {
        assertEquals("follow", Tasks.type("Suivre le compte @demo"))
        assertEquals("like", Tasks.type("Aimez cette publication"))
        assertEquals("comment", Tasks.type("Commentez cette publication"))
        assertEquals("story", Tasks.type("Regardez cette story"))
        assertEquals("vue", Tasks.type("Regardez la vidéo pendant 15 secondes"))
        assertEquals("save", Tasks.type("Enregistrez cette publication"))
        assertEquals("repost", Tasks.type("Repostez cette publication"))
    }

    @Test
    fun prioritizesTheInstagramMissionTitleOverSecondaryWords() {
        assertEquals("follow", Tasks.type("Abonnement sur Instagram @lic_giselle · places : 1,000 · commentaire : X"))
        assertEquals("like", Tasks.type("J'aime sur Instagram · places : 200"))
        assertEquals("comment", Tasks.type("Commentaire sur Instagram @demo · places : 100"))
    }

    @Test
    fun rejectsOtherSocialNetworks() {
        assertEquals(null, Tasks.type("Like cette vidéo sur YouTube"))
        assertEquals(null, Tasks.type("Follow ce compte TikTok"))
    }

    @Test
    fun parsesInstagramProfilePublicationAndStoryLinks() {
        assertEquals("profil", Tasks.analyserLien("https://www.instagram.com/demo/")?.kind)
        assertEquals("publication", Tasks.analyserLien("https://www.instagram.com/p/ABC123/")?.kind)
        assertEquals("story", Tasks.analyserLien("https://www.instagram.com/stories/demo/123456/")?.kind)
        assertEquals(null, Tasks.analyserLien("https://example.com/demo/"))
    }

    @Test
    fun parsesCompleteRequestedViewingDurations() {
        assertEquals(15, Tasks.duree("Regardez la vidéo pendant 15 secondes"))
        assertEquals(90, Tasks.duree("Regardez la vidéo pendant 1 minute 30 secondes"))
        assertEquals(120, Tasks.duree("Regardez la vidéo pendant 2 minutes"))
        assertEquals(5400, Tasks.duree("Regardez la vidéo pendant 1 h 30"))
        assertEquals(15, Tasks.duree("Regardez la vidéo en entier"))
        assertEquals(5, Tasks.duree("Regardez la vidéo"))
    }

    @Test
    fun parsesOnlyExplicitPlatformRestrictionDurations() {
        assertEquals(900, Tasks.delaiLimite("Limite atteinte : réessayez dans 15 minutes"))
        assertEquals(5400, Tasks.delaiLimite("Limite horaire : attente de 1 h 30"))
        assertEquals(30, Tasks.delaiLimite("Try again in 30 seconds"))
        assertEquals(0, Tasks.delaiLimite("Limite atteinte"))
        assertEquals(0, Tasks.delaiLimite("Durée vidéo : 15 secondes"))
        assertEquals(900, Tasks.delaiLimite("Hourly limit: wait 15 minutes"))
    }

    @Test
    fun extractsRequestedCommentFromInstruction() {
        assertEquals("Très belle publication !", Tasks.extraireCommentaire(listOf(
            "Consigne",
            "Commentaire",
            "Très belle publication !"
        )))
        assertEquals("Bravo pour ce travail", Tasks.extraireCommentaire(listOf(
            "Publier le commentaire « Bravo pour ce travail »"
        )))
    }

    @Test
    fun identifiesProofAndTaskAvailabilityFromPanelText() {
        val panel = Tasks.lirePanneau(
            texte = "Aimez cette publication. Capture d'écran de l'action. 3 places",
            liens = listOf("https://www.instagram.com/p/ABC123/"),
            commentaire = "",
            champFichier = false,
            boutons = listOf("Commencer", "Vérifier")
        )
        assertEquals("like", panel.type)
        assertTrue(panel.preuve)
        assertEquals(3, panel.places)
        assertTrue(panel.verifier)
        assertTrue(Tasks.estValide(panel))
        assertFalse(Tasks.placesVides(panel.texte))
        assertTrue(Tasks.placesVides("Toutes les places sont prises"))
    }

    @Test
    fun recognizesAnExplicitFileInputAsProofRequirement() {
        val panel = Tasks.lirePanneau(
            texte = "Suivre le compte @demo",
            liens = listOf("https://www.instagram.com/demo/"),
            commentaire = "",
            champFichier = true,
            boutons = listOf("Commencer")
        )
        assertNotNull(panel)
        assertTrue(panel.preuve)
    }
}
