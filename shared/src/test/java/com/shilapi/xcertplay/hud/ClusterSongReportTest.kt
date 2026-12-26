package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** #1110: the report had no dashboard song settings, gate, ADB access or write result. */
class ClusterSongReportTest {
    @Test fun theLineCarriesSettingsGateAccessAndTheLastWrite() {
        assertEquals(
            "Dashboard song: clusterSong=true clusterSongGate=true clusterSongOnChange=false clusterSongArtist=true " +
                "clusterSongWorker=false; " +
                "since app start: gate=opened, back to CarPlay adbAccess=READY lastWrite=rejected (source=0 state=0 text=-1) 12s ago " +
                "writes accepted=3 rejected=1 unanswered=0",
            ClusterSongReport.line(clusterSong = true, clusterSongGate = true, clusterSongOnChange = false,
                gate = "opened, back to CarPlay", adbAccess = "READY",
                lastWrite = "rejected (source=0 state=0 text=-1)", lastWriteAgeSeconds = 12,
                accepted = 3, rejected = 1, unanswered = 0),
        )
        assertEquals(
            "Dashboard song: clusterSong=false clusterSongGate=false clusterSongOnChange=false clusterSongArtist=true " +
                "clusterSongWorker=false; " +
                "since app start: gate=off adbAccess=not tried lastWrite=none writes accepted=0 rejected=0 unanswered=0",
            ClusterSongReport.line(false, false, false, "not tried", null, "none", null, 0, 0, 0),
        )
    }

    // The experimental writer's line says whether the car confirmed the music source and which ID the car's
    // SDK gave, so a driver's report shows why the card did or did not change.
    @Test fun theExperimentalWriterAddsTheSourceConfirmationAndTheSdkSourceId() {
        assertEquals(
            "Dashboard song: clusterSong=true clusterSongGate=false clusterSongOnChange=false clusterSongArtist=false " +
                "clusterSongWorker=true; since app start: gate=off adbAccess=READY lastWrite=writer not running (not-ready) " +
                "writes accepted=0 rejected=0 unanswered=0 sourceConfirmed=false sourceFeature=unsupported-0x33f00030",
            ClusterSongReport.line(true, false, false, "not tried", "READY", "writer not running (not-ready)", null,
                0, 0, 0, clusterSongArtist = false, clusterSongWorker = true, sourceConfirmed = false,
                sourceFeature = "unsupported-0x33f00030"),
        )
        assertEquals("0x43e00030", ClusterSongWriteResult.sourceFeature(
            "source=0\nstate=0\ntext=0\ntiming contextMs:1 deviceMs:2 sourceMs:0 stateMs:0 textMs:0 sourceFeature:0x43e00030"))
        assertEquals(null, ClusterSongWriteResult.sourceFeature("source=0\ntiming contextMs:1"))
        // Only the note's own characters pass; nothing after them.
        assertEquals("unavailable-NoSuchFieldException",
            ClusterSongWriteResult.sourceFeature("timing sourceFeature:unavailable-NoSuchFieldException"))
        assertEquals(null, ClusterSongWriteResult.sourceFeature("timing sourceFeature:Bohemian=Rhapsody"))
    }

    @Test fun aRejectedWriteKeepsNamesNumbersAndErrorTypesButNoSongText() {
        assertEquals("source=0 state=0 text=-1",
            ClusterSongWriteResult.summary("source=0\nstate=0\ntext=-1\n"))
        assertEquals("write=ERR ClassNotFoundException",
            ClusterSongWriteResult.summary("write=ERR java.lang.ClassNotFoundException: android.hardware.bydauto.Foo"))
        assertEquals("source=0 state=0 text=ERR",
            ClusterSongWriteResult.summary("source=0\nstate=0\ntext=ERR too long"))
        assertEquals("no result lines", ClusterSongWriteResult.summary("Killed"))
        val leaked = ClusterSongWriteResult.summary("Bohemian Rhapsody=Queen\nsource=0")
        assertEquals("other=ERR source=0", leaked)
        assertFalse(leaked.contains("Queen") || leaked.contains("Bohemian"))
    }
}
