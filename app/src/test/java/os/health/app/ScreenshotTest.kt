package os.health.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import os.health.app.data.Repo
import os.health.app.importer.LabImporter
import os.health.app.importer.StageResult
import os.health.app.vault.Vault
import os.health.app.ui.*
import os.health.core.voice.EnglishParser
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** Renders every main screen with SYNTHETIC data so they can be reviewed before installing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val out = System.getProperty("user.dir") + "/build/screens"

    private fun repo(): Pair<Repo, String> {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "s" + System.nanoTime())))
        val imp = LabImporter(repo.vault)
        val st = imp.stageZip(javaClass.getResourceAsStream("/synthetic/HealthOS_Import_synthetic.zip")!!) as StageResult.Staged
        imp.commit(st.batchId)
        val now = ZonedDateTime.of(2026, 12, 14, 8, 30, 0, 0, ZoneId.of("Europe/Lisbon"))
        listOf("Yesterday at two in the afternoon I drank coffee and last night I woke up at three",
            "Squat 95 kilos eight reps and my elbow bothered me again", "I'm stressed and I slept badly")
            .forEach { t -> repo.saveCapture(t, EnglishParser.parse(t, now), now, "typed", "en") }
        return repo to st.batchId
    }

    private fun shot(name: String, he: Boolean = true, content: @Composable () -> Unit) {
        compose.setContent { HealthTheme(he) { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() } } }
        compose.onRoot().captureRoboImage("$out/$name.png")
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRoot() = this.onNode(androidx.compose.ui.test.isRoot())

    @Test fun homeIdleHe() = shot("01_home_idle_he") { HomeScreen("החשבון שלי", emptyList(), 0, {}, {}, {}, {}, {}, {}, {}, {}, {}) }
    @Test fun homeIdleEn() = shot("02_home_idle_en", he = false) { HomeScreen("My account", emptyList(), 0, {}, {}, {}, {}, {}, {}, {}, {}, {}) }

    @Test fun homeActiveHe() {
        val (r, _) = repo()
        r.addCareItem("רופא עור", java.time.LocalDate.now().minusDays(1), os.health.core.care.CareOrigin.USER_SCHEDULE)
        val (cards, total) = homeCards(r, true)
        shot("03_home_active_he") { HomeScreen("החשבון שלי", HomeRules.order(cards), total, {}, {}, {}, {}, {}, {}, {}, {}, {}) }
    }

    @Test fun labsHe() { val (r, _) = repo(); shot("04_labs_he") { LabsOverview(r.insights(), true, r.reviewQueue().size, {}, {}, {}, {}, {}) } }
    @Test fun labsEn() { val (r, _) = repo(); shot("05_labs_en", he = false) { LabsOverview(r.insights(), false, r.reviewQueue().size, {}, {}, {}, {}, {}) } }

    @Test fun seriesHe() {
        val (r, _) = repo()
        r.saveNote("LDL", "בדיקה סינתטית")
        val ldl = r.insights().markers.single { it.analysis.series.analyte?.code == "LDL" }
        shot("06_series_ldl_he") { SeriesDetail(ldl.analysis, true, {}, {}, insight = ldl) }
    }

    @Test fun advisorReportHe() {
        val reply = os.health.core.advisor.AdvisorReply(
            summary = "סיכום סינתטי: התמונה הכללית יציבה, שני דברים דורשים מעקב.",
            findings = listOf(os.health.core.advisor.AdvisorReply.Finding("LDL עולה", "עלה בשלוש בדיקות.", "2025-03 95 → 2026-02 118 mg/dL", "strong", "high", "לבדוק ApoB בבדיקה הבאה.")),
            supplements = listOf(os.health.core.advisor.AdvisorReply.SupplementVerdict("Vitamin D3", "keep", "הרמה תקינה.", "להמשיך במינון הנוכחי."),
                os.health.core.advisor.AdvisorReply.SupplementVerdict("Iron", "stop", "פריטין גבוה.", "להפסיק ולבדוק שוב בעוד 3 חודשים.")),
            experiments = listOf(os.health.core.advisor.AdvisorReply.SuggestedExperiment("פחות שומן רווי", "להחליף חמאה בשמן זית", "LDL", 12, "LDL ו־ApoB")),
            nextTests = listOf(os.health.core.advisor.AdvisorReply.NextTest("ApoB", "המדד המרכזי לסיכון לב")),
            doctorQuestions = listOf("האם צריך לבדוק ApoB?"), caveats = "סינתטי בלבד.")
        val r = os.health.app.data.AdvisorReportEntity("x", "v", "REVIEW", 1_797_000_000_000L, "gemini", "models/gemini-3-flash", null,
            os.health.core.advisor.AdvisorReplies.encode(reply), 1000)
        shot("20_advisor_report_he") { AdvisorReportScreen(r, true, emptySet(), {}, {}, {}) }
    }
    @Test fun advisorHomeHe() {
        val cfg = os.health.app.vault.ProviderConfig("gemini", "", "models/gemini-3-flash", "k", enabled = true)
        shot("21_advisor_home_he") { AdvisorHome(AdvisorHomeData(cfg, true, emptyList(), emptyList()), true, null, {}, {}, {}, {}, {}, { _, _ -> }, {}) }
    }
    @Test fun advisorSetupHe() = shot("22_advisor_setup_he") { AdvisorSetupScreen(null, os.health.core.advisor.AdvisorProfile(), true, { _, _ -> }, { _, _ -> }, {}) }

    private fun trainingRepo(): os.health.app.data.Repo {
        val (r, _) = repo()
        val t = r.training
        val pid = t.saveProgram(os.health.core.training.ProgramText.parse("אימון A\nסקוואט 3x8 90 ק\"ג\nלחיצת חזה 3x8 70 ק\"ג\nחתירה בכבל 3x10 55 ק\"ג\nאימון B\nדדליפט 3x6 110 ק\"ג\nמתח 3x8"),
            java.time.LocalDate.now().minusWeeks(5), null)
        val ex = r.db.training().exercises(pid)
        val (cs, _) = t.checkpoint(pid, "START")
        t.saveCheckpoint(cs.copy(bodyWeights = "67.0,67.4", bodyFatPct = "15.2", muscle = "31.5", muscleUnit = "kg", waistCm = "80"),
            ex.map { os.health.app.data.TrainingMeasureEntity("", "", "", it.id, it.weightKg, 8, 2) })
        t.saveAnalysis(pid, os.health.core.training.TrainingJson.json.encodeToString(os.health.core.training.ProgramAnalysis.serializer(),
            os.health.core.training.ProgramAnalysis(listOf(os.health.core.training.ProgramAnalysis.Item("רגליים: 6 סטים בשבוע", "סינתטי: מעט לעומת פלג גוף עליון."),
                os.health.core.training.ProgramAnalysis.Item("משיכה מול דחיפה מאוזנת", "סינתטי.")), listOf(os.health.core.training.ProgramAnalysis.Section("נפח", "סינתטי.")))), "m")
        t.logPain(pid, "לחיצת חזה", "PAIN", "elbow", null)
        return r
    }
    @Test fun trainingHomeHe() {
        val r = trainingRepo(); val v = r.training.view(r.training.active()!!.id)!!
        shot("30_training_home_he") { TrainingHome(v, true, "A", null, null, true, null, null, {}, {}, {}, { _, _ -> }, { _, _, _, _ -> }, {}, {}, {}, {}, {}) }
    }
    @Test fun trainingCheckpointHe() {
        val r = trainingRepo(); val pid = r.training.active()!!.id; val (c, ms) = r.training.checkpoint(pid, "END")
        shot("31_training_checkpoint_he") { TrainingCheckpointScreen("END", r.db.training().exercises(pid), c, ms, null, false, true, {}, { _, _ -> }, {}) }
    }
    @Test fun trainingReviewHe() {
        val r = trainingRepo(); val pid = r.training.active()!!.id; val ex = r.db.training().exercises(pid)
        val (c, _) = r.training.checkpoint(pid, "END")
        r.training.saveCheckpoint(c.copy(bodyWeights = "68.1", bodyFatPct = "14.0", muscle = "32.4", muscleUnit = "kg", waistCm = "78.5"),
            ex.mapIndexed { i, e -> os.health.app.data.TrainingMeasureEntity("", "", "", e.id, e.weightKg?.let { w -> if (i % 2 == 0) (w.toBigDecimal() + java.math.BigDecimal(5)).toPlainString() else w }, if (i == 1) 10 else 8, 2) })
        val v = r.training.view(pid)!!
        val rv = os.health.core.training.EndReview("סיכום סינתטי: שלושה תרגילים השתפרו.", listOf("להוסיף סטים לרגליים.", "לבדוק את המרפק."))
        shot("32_training_review_he") { TrainingReviewScreen(v, rv, null, null, null, true, false, true, {}, {}) }
    }
    @Test fun trainingEditHe() = shot("33_training_edit_he") {
        TrainingEditScreen(os.health.core.training.ProgramText.parse("אימון A\nסקוואט 3x8 90 ק\"ג\nאימון B\nדדליפט 3x6 110 ק\"ג"), true, { _, _ -> }, {})
    }

    @Test fun reviewHe() {
        val (r, _) = repo()
        val item = reviewItems(r).single()
        shot("07_review_row_he") { ReviewRowScreen(item, null, true, {}, {}) }
    }

    @Test fun importPreviewHe() {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "p" + System.nanoTime())))
        val st = LabImporter(repo.vault).stageZip(javaClass.getResourceAsStream("/synthetic/HealthOS_Import_synthetic.zip")!!) as StageResult.Staged
        shot("08_import_preview_he") { ImportPreview(st.summary, true, {}, {}, {}) }
    }

    @Test fun timelineHe() { val (r, _) = repo(); shot("09_timeline_he") { TimelineScreen(r.timeline(), true) {} } }
    @Test fun askHe() { val (r, _) = repo(); shot("10_ask_he") { AskScreen(true, { r.search(it) }, r.analyses(), {}, {}, {}, {}) } }
    @Test fun visitEn() { val (r, _) = repo(); shot("11_visit_summary_en", he = false) { VisitSummaryScreen(buildVisitSummary(r, false), {}, {}) } }
    @Test fun settingsHe() = shot("12_settings_he") { SettingsScreen(true, true, emptyList(), {}, {}, SpeechInfo(null, emptyList()), null, {}, {}, { true }, {}, {}, {}) }
    @Test fun recoveryHe() = shot("13_recovery_code_he") { RecoveryCodeScreen("7KQ2-M9XD-4TPA-RW3H-ZC8N-5BVE-JY61-QF0G") { true } }
    @Test fun welcome() = shot("14_welcome") { WelcomeScreen({}, {}) }

    @Test fun voiceHe() = shot("15_voice_he") {
        Column(Modifier.fillMaxSize(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom) {
            SavedBar(listOf("CAFFEINE", "SLEEP_AWAKENING"), true, {}, {})
            VoicePanel(VoiceUi.Listening("Yesterday at two in the afternoon I drank coffee"), {}, {}, {}, {}, {})
        }
    }

    @Test fun recordingHe() = shot("17_recording_he") {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { VoicePanel(VoiceUi.Recording(7), {}, {}, {}, {}, {}) }
    }

    @Test fun supplementsHe() {
        val (r, _) = repo()
        val now = ZonedDateTime.of(2026, 12, 14, 8, 30, 0, 0, ZoneId.of("Europe/Lisbon"))
        val t = "I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and fish oil every morning"
        r.saveCapture(t, EnglishParser.parse(t, now), now, "typed", "en")
        val t2 = "I increased vitamin D to 4000 IU"
        r.saveCapture(t2, EnglishParser.parse(t2, now), now, "typed", "en")
        shot("18_supplements_he") { SupplementsScreen(r.activeRegimens(), r.stoppedRegimens(), r.pendingRegimenChanges().map { it to r.payload(it) }, true, {}, {}, {}, {}, {}) }
    }

    @Test fun sleepHe() {
        val day = java.time.LocalDate.parse("2026-12-15")
        val rows = (0 until 7).map { i -> os.health.app.wearable.DayRow(day.minusDays(i.toLong()), if (i == 2) null else 400 + i * 7, 30 + i, 58 + i % 3, 42 - i, 7000 + i * 811, 96.0, 14.5, if (i % 2 == 0) 45 else null) }
        val d = WearableData(androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE, true, os.health.app.wearable.HealthConnectSync(ctx).readPermissions, rows,
            os.health.app.wearable.WearableSummary.coverage(rows), listOf("com.fitbit.FitbitMobile"), 1765830000000)
        shot("19_sleep_he") { SleepFitnessScreen(d, true, false, {}, {}, {}) }
    }

    @Test fun clarifyEn() {
        val p = EnglishParser.parse("I took five... actually half", ZonedDateTime.now())
        shot("16_clarify_en", he = false) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { Clarification(p.events.single(), false, { _, _ -> }, {}) } }
    }
}
