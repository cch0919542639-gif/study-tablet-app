package com.study.tablet;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 高中智能學習平板主介面（橫向雙欄 Kiosk 架構）：
 * - 左側：國文、英文、地科、數學 教材精讀與離線隨堂測驗
 * - 右側：英漢翻譯（離線字典 + 受控 AI）、數學分步解題教學（含算式草稿紙）、AI 課業助教
 * - 頂部：學科切換、Kiosk 鎖定狀態與管理員 PIN 碼設定
 */
public class MainActivity extends Activity {

    private static final String PREFS_NAME = "study_tablet_prefs";
    private static final String KEY_ENDPOINT_URL = "cloud_endpoint_url";
    private static final String KEY_CURRICULUM_URL = "curriculum_sync_url";
    private static final String KEY_VERSION_URL = "app_version_url";
    private static final String KEY_KIOSK_ENABLED = "kiosk_enabled";
    private static final String KEY_PIN_HASH = "admin_pin_hash";
    private static final String KEY_PIN_SALT = "admin_pin_salt";
    private static final String KEY_BREAK_MINS = "break_reminder_mins";
    private static final String DEFAULT_CURRICULUM_URL =
            "https://raw.githubusercontent.com/cch0919542639-gif/study-tablet-app/main/app/src/main/assets/curriculum_seed.json";
    private static final String DEFAULT_VERSION_URL =
            "https://raw.githubusercontent.com/cch0919542639-gif/study-tablet-app/main/version.json";

    private static final String[] FOCUS_NUDGES = {
            "💡 專注小提醒：遇到不懂的英文單字，可直接在右側「翻譯」查詢離線字典喔！",
            "📐 專注小提醒：數學題卡住時，先試著在右側「草稿紙」畫圖列式，再點「提示 1」。",
            "✨ 你已經專注學習一段時間了，保持現在的節奏，一步步把基礎打穩！",
            "📝 專注小提醒：讀完一個單元後，試著切換到「隨堂測驗」檢驗自己是否真的懂了。"
    };

    private static final String[] SUBJECTS = {
            "國文", "英文", "數學", "物理", "化學", "生物", "地科", "歷史", "地理", "公民"
    };
    private static final String[] GRADES = {"全部", "高一", "高二", "高三"};

    private StudyDatabaseHelper dbHelper;
    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private String currentSubject = "國文";
    private String currentGrade = "全部";
    private String currentLeftMode = "lesson"; // "lesson" | "quiz"
    private String currentRightTool = "translate"; // "translate" | "math" | "ai" | "portal"

    private int selectedLessonIdx = 0;
    private int selectedMathIdx = 0;
    private int mathHintStep = 0; // 0=題目, 1=提示1, 2=提示2, 3=詳解與答案
    private String mathUserAnswer = "";
    private int mathCheckState = 0; // 0=未核對, 1=答對, -1=答錯
    private int selectedQuizIdx = 0;
    private boolean vocabQuizMode = false;
    private boolean examQuizMode = false;
    private boolean showMindMap = true;
    private boolean lessonChallengeMode = false;
    private StudyDatabaseHelper.Lesson challengeLesson = null;
    private final List<StudyDatabaseHelper.QuizQuestion> challengeQuestions = new java.util.ArrayList<>();
    private final java.util.Map<Integer, String> challengeAnswers = new java.util.HashMap<>();
    private final java.util.Set<Long> challengeUsedQuizIds = new java.util.HashSet<>();
    private String lastLoggedLessonTitle = "";
    private String lastRewardedQuizQ = "";
    private String lastRewardedMathQ = "";

    private final Handler studyHandler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private int sessionSecondsSinceFlush = 0;
    private int secondsSinceBreak = 0;
    private int nextFocusNudgeSec = 900 + new Random().nextInt(300); // 15~20 分鐘不定時提醒
    private boolean reminderDialogShowing = false;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private float ttsSpeechRate = 1.0f;

    private final Runnable studyTicker = new Runnable() {
        @Override
        public void run() {
            sessionSecondsSinceFlush += 10;
            secondsSinceBreak += 10;

            if (sessionSecondsSinceFlush >= 60) {
                dbHelper.recordStudyActivity(
                        currentSubject,
                        "專注計時",
                        "quiz".equals(currentLeftMode) ? "隨堂練習" : "教材研讀",
                        sessionSecondsSinceFlush,
                        -1);
                sessionSecondsSinceFlush = 0;
                // 僅記錄專注時間，不於待機/掛機時自動發放 XP（須完成測驗或親自解題才可升級）
            }

            int breakMins = prefs.getInt(KEY_BREAK_MINS, 30);
            if (!reminderDialogShowing && breakMins > 0 && secondsSinceBreak >= breakMins * 60) {
                showBreakReminderDialog(breakMins);
            } else if (!reminderDialogShowing && secondsSinceBreak >= nextFocusNudgeSec) {
                nextFocusNudgeSec = secondsSinceBreak + 900 + random.nextInt(360);
                showFocusNudgeDialog();
            }

            studyHandler.postDelayed(this, 10000);
        }
    };

    // UI 元件參照
    private TextView tvKioskBadge;
    private Button btnHonorBadge;
    private final Button[] subjectBtns = new Button[SUBJECTS.length];
    private LinearLayout topBar;
    private LinearLayout bodyLayout;
    private LinearLayout leftContentContainer;
    private TextView splitHandle;
    private LinearLayout rightToolContainer;
    private float leftSplitWeight = 55f;
    private boolean rightFullScreen = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        dbHelper = new StudyDatabaseHelper(this);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        initTts();

        buildRootUi();
        refreshLeftPanel();
        refreshRightPanel();
        applyKioskPolicyIfEnabled();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKioskPolicyIfEnabled();
        updateKioskBadge();
        studyHandler.removeCallbacks(studyTicker);
        studyHandler.postDelayed(studyTicker, 10000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopSpeaking();
        studyHandler.removeCallbacks(studyTicker);
        if (sessionSecondsSinceFlush >= 10) {
            dbHelper.recordStudyActivity(currentSubject, "專注計時", "離開前累計", sessionSecondsSinceFlush, -1);
            sessionSecondsSinceFlush = 0;
        }
    }

    @Override
    public void onBackPressed() {
        if (prefs.getBoolean(KEY_KIOSK_ENABLED, false)) {
            Toast.makeText(this, "Kiosk 專注模式已鎖定，請聯絡家長/管理員解鎖", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        studyHandler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        if (dbHelper != null) dbHelper.close();
    }

    // ==================== 介面建置 ====================

    private void buildRootUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F4F6F9"));

        // 1. 頂部導覽列
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#1E293B"));
        topBar.setPadding(dp(14), dp(8), dp(14), dp(8));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("🎓 高中智能學習系統");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        topBar.addView(tvTitle);

        tvKioskBadge = new TextView(this);
        tvKioskBadge.setTextSize(11);
        tvKioskBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.setMargins(dp(10), 0, dp(14), 0);
        topBar.addView(tvKioskBadge, badgeLp);
        updateKioskBadge();

        // 10 科可水平滑動切換列
        HorizontalScrollView subjScroll = new HorizontalScrollView(this);
        subjScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout subjRow = new LinearLayout(this);
        subjRow.setOrientation(LinearLayout.HORIZONTAL);
        subjRow.setGravity(Gravity.CENTER_VERTICAL);

        for (int i = 0; i < SUBJECTS.length; i++) {
            final String subj = SUBJECTS[i];
            Button btn = new Button(this);
            btn.setText(subj);
            btn.setTextSize(13);
            btn.setAllCaps(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            lp.setMargins(dp(3), 0, dp(3), 0);
            btn.setPadding(dp(12), 0, dp(12), 0);
            btn.setOnClickListener(v -> {
                currentSubject = subj;
                selectedLessonIdx = 0;
                selectedQuizIdx = 0;
                showMindMap = true;
                lessonChallengeMode = false;
                if ("英文".equals(subj)) currentRightTool = "translate";
                else if ("數學".equals(subj)) currentRightTool = "math";
                updateSubjectButtonStyles();
                refreshLeftPanel();
                refreshRightPanel();
            });
            subjectBtns[i] = btn;
            subjRow.addView(btn, lp);
        }
        subjScroll.addView(subjRow);
        updateSubjectButtonStyles();

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        scrollLp.setMargins(0, 0, dp(8), 0);
        topBar.addView(subjScroll, scrollLp);

        Button btnSync = makeTopActionBtn("🔄 同步教材", "#0EA5E9");
        btnSync.setOnClickListener(v -> triggerCloudSync());
        topBar.addView(btnSync);

        btnHonorBadge = makeTopActionBtn("🏆 LV.1", "#D97706");
        LinearLayout.LayoutParams hLp = (LinearLayout.LayoutParams) btnHonorBadge.getLayoutParams();
        hLp.setMargins(dp(6), 0, 0, 0);
        btnHonorBadge.setOnClickListener(v -> showGamifyHubDialog());
        topBar.addView(btnHonorBadge);
        updateHonorBadge();

        Button btnAdmin = makeTopActionBtn("⚙️ 管理員", "#475569");
        LinearLayout.LayoutParams adminLp = (LinearLayout.LayoutParams) btnAdmin.getLayoutParams();
        adminLp.setMargins(dp(8), 0, 0, 0);
        btnAdmin.setOnClickListener(v -> openAdminPinGate());
        topBar.addView(btnAdmin);

        root.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. 雙欄主體（左 55% 教材與測驗，右 45% 學習工具與 AI 助教，支援拖拉調整比例與一鍵全螢幕）
        bodyLayout = new LinearLayout(this);
        bodyLayout.setOrientation(LinearLayout.HORIZONTAL);
        bodyLayout.setPadding(dp(10), dp(10), dp(10), dp(10));

        leftContentContainer = new LinearLayout(this);
        leftContentContainer.setOrientation(LinearLayout.VERTICAL);
        leftContentContainer.setBackgroundDrawable(makeCardBg("#FFFFFF", "#E2E8F0"));
        leftContentContainer.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, leftSplitWeight);
        bodyLayout.addView(leftContentContainer, leftLp);

        splitHandle = new TextView(this);
        splitHandle.setText("⋮");
        splitHandle.setTextSize(16);
        splitHandle.setTypeface(null, Typeface.BOLD);
        splitHandle.setTextColor(Color.parseColor("#64748B"));
        splitHandle.setGravity(Gravity.CENTER);
        splitHandle.setBackgroundDrawable(makeRoundBg("#E2E8F0", 6));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(14), ViewGroup.LayoutParams.MATCH_PARENT);
        handleLp.setMargins(dp(4), 0, dp(4), 0);
        splitHandle.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_MOVE && bodyLayout.getWidth() > 0) {
                int[] loc = new int[2];
                bodyLayout.getLocationOnScreen(loc);
                float relX = event.getRawX() - loc[0];
                float ratio = (relX / bodyLayout.getWidth()) * 100f;
                leftSplitWeight = Math.max(25f, Math.min(75f, ratio));
                applySplitLayout();
            }
            return true;
        });
        bodyLayout.addView(splitHandle, handleLp);

        rightToolContainer = new LinearLayout(this);
        rightToolContainer.setOrientation(LinearLayout.VERTICAL);
        rightToolContainer.setBackgroundDrawable(makeCardBg("#FFFFFF", "#E2E8F0"));
        rightToolContainer.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100f - leftSplitWeight);
        bodyLayout.addView(rightToolContainer, rightLp);

        root.addView(bodyLayout, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        applySplitLayout();
    }

    private Button makeTopActionBtn(String text, String colorHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setBackgroundDrawable(makeRoundBg(colorHex, 6));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        return b;
    }

    private void updateSubjectButtonStyles() {
        for (int i = 0; i < SUBJECTS.length; i++) {
            boolean active = SUBJECTS[i].equals(currentSubject);
            subjectBtns[i].setBackgroundDrawable(makeRoundBg(active ? "#2563EB" : "#334155", 6));
            subjectBtns[i].setTextColor(active ? Color.WHITE : Color.parseColor("#CBD5E1"));
            subjectBtns[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void updateKioskBadge() {
        boolean locked = isInLockTaskMode() || prefs.getBoolean(KEY_KIOSK_ENABLED, false);
        tvKioskBadge.setText(locked ? "🔒 專注鎖定中 (禁連外網)" : "🔓 練習模式");
        tvKioskBadge.setTextColor(Color.WHITE);
        tvKioskBadge.setBackgroundDrawable(makeRoundBg(locked ? "#059669" : "#D97706", 10));
    }

    // ==================== 左側：學科教材與隨堂測驗 ====================

    private void refreshLeftPanel() {
        leftContentContainer.removeAllViews();

        // 模式切換列（教材精讀 / 隨堂測驗）
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvHeader = new TextView(this);
        tvHeader.setText("📚 " + currentSubject + "學習區");
        tvHeader.setTextSize(16);
        tvHeader.setTextColor(Color.parseColor("#0F172A"));
        tvHeader.setTypeface(null, Typeface.BOLD);
        modeRow.addView(tvHeader, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnLessonTab = makeTabBtn("📖 教材精讀", "lesson".equals(currentLeftMode));
        btnLessonTab.setOnClickListener(v -> {
            currentLeftMode = "lesson";
            refreshLeftPanel();
        });
        modeRow.addView(btnLessonTab);

        Button btnQuizTab = makeTabBtn("📝 隨堂測驗", "quiz".equals(currentLeftMode));
        LinearLayout.LayoutParams qLp = (LinearLayout.LayoutParams) btnQuizTab.getLayoutParams();
        qLp.setMargins(dp(6), 0, 0, 0);
        btnQuizTab.setOnClickListener(v -> {
            currentLeftMode = "quiz";
            refreshLeftPanel();
        });
        modeRow.addView(btnQuizTab);

        leftContentContainer.addView(modeRow);

        // 年級分類篩選列（全部 / 高一 / 高二 / 高三）
        LinearLayout gradeRow = new LinearLayout(this);
        gradeRow.setOrientation(LinearLayout.HORIZONTAL);
        gradeRow.setGravity(Gravity.CENTER_VERTICAL);
        gradeRow.setPadding(0, dp(8), 0, dp(4));

        TextView tvGradeLabel = new TextView(this);
        tvGradeLabel.setText("年級：");
        tvGradeLabel.setTextSize(12);
        tvGradeLabel.setTextColor(Color.parseColor("#64748B"));
        gradeRow.addView(tvGradeLabel);

        for (final String g : GRADES) {
            boolean active = g.equals(currentGrade);
            Button gBtn = new Button(this);
            gBtn.setText(g);
            gBtn.setTextSize(12);
            gBtn.setAllCaps(false);
            gBtn.setBackgroundDrawable(makeRoundBg(active ? "#0F766E" : "#F1F5F9", 6));
            gBtn.setTextColor(active ? Color.WHITE : Color.parseColor("#475569"));
            gBtn.setPadding(dp(12), 0, dp(12), 0);
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            gLp.setMargins(dp(4), 0, dp(4), 0);
            gBtn.setOnClickListener(v -> {
                currentGrade = g;
                selectedLessonIdx = 0;
                selectedQuizIdx = 0;
                lessonChallengeMode = false;
                refreshLeftPanel();
            });
            gradeRow.addView(gBtn, gLp);
        }
        leftContentContainer.addView(gradeRow);

        if ("lesson".equals(currentLeftMode)) {
            renderLessonView();
        } else {
            renderQuizView();
        }
    }

    private void renderLessonView() {
        List<StudyDatabaseHelper.Lesson> lessons = dbHelper.getLessonsBySubjectAndGrade(currentSubject, currentGrade);
        if (lessons.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("目前尚無「" + currentSubject + "（" + currentGrade + "）」離線教材，可切換「全部」年級或由管理員同步雲端資料。");
            empty.setPadding(0, dp(20), 0, 0);
            leftContentContainer.addView(empty);
            return;
        }
        if (selectedLessonIdx >= lessons.size()) selectedLessonIdx = 0;

        java.util.Map<String, Integer> statusMap = dbHelper.getLessonStatusMap(currentSubject);
        int passedCount = 0;
        int readCount = 0;
        for (StudyDatabaseHelper.Lesson l : lessons) {
            Integer st = statusMap.get(currentSubject + "|" + l.title);
            if (st != null && st == 2) passedCount++;
            else if (st != null && st == 1) readCount++;
        }
        int pct = lessons.isEmpty() ? 0 : (passedCount * 100 / lessons.size());

        // 學科學習進度總覽列 + 心智圖切換鈕
        LinearLayout progRow = new LinearLayout(this);
        progRow.setOrientation(LinearLayout.HORIZONTAL);
        progRow.setGravity(Gravity.CENTER_VERTICAL);
        progRow.setBackgroundDrawable(makeRoundBg("#F0F9FF", 8));
        progRow.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prLp.setMargins(0, dp(4), 0, dp(6));

        TextView tvProg = new TextView(this);
        tvProg.setText("📊 " + currentSubject + "（" + currentGrade + "）進度：已通關 "
                + passedCount + "/" + lessons.size() + " 課（" + pct + "%）｜📖 已讀 " + readCount);
        tvProg.setTextSize(12);
        tvProg.setTypeface(null, Typeface.BOLD);
        tvProg.setTextColor(Color.parseColor("#0369A1"));
        progRow.addView(tvProg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnToggleMap = makeActionBtn(showMindMap ? "📖 進入課文" : "🗺️ 課程樹狀圖", "#0F766E");
        btnToggleMap.setOnClickListener(v -> {
            lessonChallengeMode = false;
            showMindMap = !showMindMap;
            refreshLeftPanel();
        });
        progRow.addView(btnToggleMap);
        leftContentContainer.addView(progRow, prLp);

        if (lessonChallengeMode && challengeLesson != null) {
            renderLessonChallengeView(lessons);
            return;
        }
        if (showMindMap) {
            renderLessonMindMap(lessons, statusMap);
            return;
        }

        StudyDatabaseHelper.Lesson current = lessons.get(selectedLessonIdx);
        // 標記為已讀，不再於閱讀/滑動時直接贈送積分，須通過測驗才給分
        dbHelper.markLessonRead(currentSubject, current.grade, current.title);
        if (!current.title.equals(lastLoggedLessonTitle)) {
            lastLoggedLessonTitle = current.title;
            dbHelper.recordStudyActivity(currentSubject, "閱讀教材", current.title, 0, -1);
        }

        // 精簡導覽列（上一課 / 目前位置 / 下一課）
        LinearLayout navRow = new LinearLayout(this);
        navRow.setOrientation(LinearLayout.HORIZONTAL);
        navRow.setGravity(Gravity.CENTER_VERTICAL);
        navRow.setPadding(0, 0, 0, dp(6));

        Button btnPrev = makeTabBtn("⬅️ 上一課", false);
        btnPrev.setOnClickListener(v -> {
            selectedLessonIdx = (selectedLessonIdx - 1 + lessons.size()) % lessons.size();
            refreshLeftPanel();
        });
        navRow.addView(btnPrev);

        TextView tvPos = new TextView(this);
        tvPos.setText("📍 第 " + (selectedLessonIdx + 1) + " / " + lessons.size() + " 課");
        tvPos.setTextSize(12);
        tvPos.setGravity(Gravity.CENTER);
        tvPos.setTextColor(Color.parseColor("#475569"));
        navRow.addView(tvPos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnNext = makeTabBtn("下一課 ➡️", false);
        btnNext.setOnClickListener(v -> {
            selectedLessonIdx = (selectedLessonIdx + 1) % lessons.size();
            refreshLeftPanel();
        });
        navRow.addView(btnNext);
        leftContentContainer.addView(navRow);

        ScrollView scroll = new ScrollView(this);
        LinearLayout contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);

        Integer curSt = statusMap.get(currentSubject + "|" + current.title);
        boolean isPassed = (curSt != null && curSt == 2);

        TextView tvUnitTitle = new TextView(this);
        tvUnitTitle.setText((isPassed ? "✅ " : "📖 ") + "[" + current.grade + "・" + current.unit + "] " + current.title);
        tvUnitTitle.setTextSize(17);
        tvUnitTitle.setTypeface(null, Typeface.BOLD);
        tvUnitTitle.setTextColor(Color.parseColor("#1E293B"));
        tvUnitTitle.setPadding(0, dp(4), 0, dp(8));
        contentBox.addView(tvUnitTitle);

        if ("英文".equals(currentSubject)) {
            LinearLayout ttsRow = new LinearLayout(this);
            ttsRow.setOrientation(LinearLayout.HORIZONTAL);
            ttsRow.setPadding(0, 0, 0, dp(8));
            Button btnReadLesson = makeActionBtn("🔊 朗讀英文內容", "#0369A1");
            btnReadLesson.setOnClickListener(v -> speakEnglish(extractEnglishForTts(current.content + "\n" + current.keyPoints)));
            Button btnStopRead = makeActionBtn("⏹️ 停止", "#64748B");
            ((LinearLayout.LayoutParams) btnStopRead.getLayoutParams()).setMargins(dp(8), 0, 0, 0);
            btnStopRead.setOnClickListener(v -> stopSpeaking());
            ttsRow.addView(btnReadLesson);
            ttsRow.addView(btnStopRead);
            contentBox.addView(ttsRow);
        }

        TextView tvBody = new TextView(this);
        tvBody.setText(current.content);
        tvBody.setTextSize(15);
        tvBody.setLineSpacing(dp(4), 1.15f);
        tvBody.setTextColor(Color.parseColor("#334155"));
        tvBody.setTextIsSelectable(true);
        tvBody.setBackgroundDrawable(makeRoundBg("#F8FAFC", 8));
        tvBody.setPadding(dp(12), dp(12), dp(12), dp(12));
        contentBox.addView(tvBody);

        TextView tvKeyHeader = new TextView(this);
        tvKeyHeader.setText("💡 重點整理與解析");
        tvKeyHeader.setTextSize(14);
        tvKeyHeader.setTypeface(null, Typeface.BOLD);
        tvKeyHeader.setTextColor(Color.parseColor("#0F766E"));
        tvKeyHeader.setPadding(0, dp(12), 0, dp(4));
        contentBox.addView(tvKeyHeader);

        TextView tvKeys = new TextView(this);
        tvKeys.setText(current.keyPoints);
        tvKeys.setTextSize(14);
        tvKeys.setLineSpacing(dp(3), 1.1f);
        tvKeys.setTextColor(Color.parseColor("#134E4A"));
        tvKeys.setTextIsSelectable(true);
        tvKeys.setBackgroundDrawable(makeRoundBg("#F0FDFA", 8));
        tvKeys.setPadding(dp(12), dp(10), dp(12), dp(10));
        contentBox.addView(tvKeys);

        if ("英文".equals(currentSubject)) {
            renderLessonVocabSection(contentBox, current);
        } else if ("數學".equals(currentSubject)) {
            renderLessonMathExamples(contentBox, current);
        } else if ("物理".equals(currentSubject) || "化學".equals(currentSubject)
                || "地理".equals(currentSubject) || "地科".equals(currentSubject)
                || "歷史".equals(currentSubject) || "公民".equals(currentSubject)) {
            renderScienceDiagramIfApplicable(contentBox, current);
        }

        // 本課通關測驗區（真閱讀真測驗才給分）
        LinearLayout challengeCard = new LinearLayout(this);
        challengeCard.setOrientation(LinearLayout.VERTICAL);
        challengeCard.setBackgroundDrawable(makeCardBg(isPassed ? "#DCFCE7" : "#FEF3C7", isPassed ? "#16A34A" : "#D97706"));
        challengeCard.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ccLp.setMargins(0, dp(14), 0, dp(8));

        TextView tvChallengeHint = new TextView(this);
        tvChallengeHint.setText(isPassed
                ? "✅ 本課已通過測驗並取得通關積分！想加強記憶可再挑戰一組相關題目。"
                : "🎯 讀完本課後，需通過本課「3 題關聯測驗（答對 2 題以上）」才算過關並獲得 +30 XP！");
        tvChallengeHint.setTextSize(13);
        tvChallengeHint.setTypeface(null, Typeface.BOLD);
        tvChallengeHint.setTextColor(Color.parseColor(isPassed ? "#166534" : "#92400E"));
        tvChallengeHint.setPadding(0, 0, 0, dp(8));
        challengeCard.addView(tvChallengeHint);

        Button btnStartChallenge = makeActionBtn(
                isPassed ? "🔄 再練習一組相關題目" : "📝 我讀完了！開始本課通關測驗",
                isPassed ? "#16A34A" : "#EA580C");
        btnStartChallenge.setOnClickListener(v -> startLessonChallenge(current, true));
        challengeCard.addView(btnStartChallenge);
        contentBox.addView(challengeCard, ccLp);

        scroll.addView(contentBox);
        leftContentContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void renderLessonMindMap(List<StudyDatabaseHelper.Lesson> lessons, java.util.Map<String, Integer> statusMap) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout treeBox = new LinearLayout(this);
        treeBox.setOrientation(LinearLayout.VERTICAL);
        treeBox.setPadding(0, dp(2), 0, dp(12));

        TextView tvLegend = new TextView(this);
        tvLegend.setText("🗺️ 課程骨幹心智圖（點選節點即可跳轉；⬜ 未讀  📖 已讀待測  ✅ 已通關）");
        tvLegend.setTextSize(12);
        tvLegend.setTextColor(Color.parseColor("#64748B"));
        tvLegend.setPadding(0, 0, 0, dp(8));
        treeBox.addView(tvLegend);

        // 依 年級 -> 主題單元(unit) 建立樹狀分組，保留課程原始索引以便跳轉
        java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, java.util.List<Integer>>> tree = new java.util.LinkedHashMap<>();
        String[] gradeOrder = {"高一", "高二", "高三"};
        for (String g : gradeOrder) {
            tree.put(g, new java.util.LinkedHashMap<>());
        }
        for (int i = 0; i < lessons.size(); i++) {
            StudyDatabaseHelper.Lesson l = lessons.get(i);
            String g = (l.grade == null || l.grade.trim().isEmpty()) ? "高一" : l.grade.trim();
            java.util.LinkedHashMap<String, java.util.List<Integer>> unitMap = tree.get(g);
            if (unitMap == null) {
                unitMap = new java.util.LinkedHashMap<>();
                tree.put(g, unitMap);
            }
            String u = (l.unit == null || l.unit.trim().isEmpty()) ? "核心單元" : l.unit.trim();
            java.util.List<Integer> idxs = unitMap.get(u);
            if (idxs == null) {
                idxs = new java.util.ArrayList<>();
                unitMap.put(u, idxs);
            }
            idxs.add(i);
        }

        for (java.util.Map.Entry<String, java.util.LinkedHashMap<String, java.util.List<Integer>>> gEntry : tree.entrySet()) {
            java.util.LinkedHashMap<String, java.util.List<Integer>> unitMap = gEntry.getValue();
            if (unitMap.isEmpty()) continue;

            int gTotal = 0;
            int gPassed = 0;
            for (java.util.List<Integer> idxs : unitMap.values()) {
                for (int idx : idxs) {
                    gTotal++;
                    Integer st = statusMap.get(currentSubject + "|" + lessons.get(idx).title);
                    if (st != null && st == 2) gPassed++;
                }
            }

            // 年級主幹標頭
            TextView tvGradeNode = new TextView(this);
            tvGradeNode.setText("🌳 " + gEntry.getKey() + "骨幹（已通關 " + gPassed + " / " + gTotal + " 課）");
            tvGradeNode.setTextSize(14);
            tvGradeNode.setTypeface(null, Typeface.BOLD);
            tvGradeNode.setTextColor(Color.WHITE);
            tvGradeNode.setBackgroundDrawable(makeRoundBg("#1E3A8A", 8));
            tvGradeNode.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams gnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gnLp.setMargins(0, dp(6), 0, dp(6));
            treeBox.addView(tvGradeNode, gnLp);

            // 各主題分枝
            for (java.util.Map.Entry<String, java.util.List<Integer>> uEntry : unitMap.entrySet()) {
                java.util.List<Integer> idxs = uEntry.getValue();
                int uPassed = 0;
                for (int idx : idxs) {
                    Integer st = statusMap.get(currentSubject + "|" + lessons.get(idx).title);
                    if (st != null && st == 2) uPassed++;
                }

                LinearLayout branchBox = new LinearLayout(this);
                branchBox.setOrientation(LinearLayout.VERTICAL);
                branchBox.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
                branchBox.setPadding(dp(10), dp(8), dp(10), dp(8));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bLp.setMargins(dp(10), 0, 0, dp(6));

                TextView tvUnitNode = new TextView(this);
                tvUnitNode.setText("┣ 📂 " + uEntry.getKey() + "（" + uPassed + "/" + idxs.size() + "）");
                tvUnitNode.setTextSize(13);
                tvUnitNode.setTypeface(null, Typeface.BOLD);
                tvUnitNode.setTextColor(Color.parseColor("#0F766E"));
                tvUnitNode.setPadding(0, 0, 0, dp(4));
                branchBox.addView(tvUnitNode);

                for (int k = 0; k < idxs.size(); k++) {
                    final int lessonIdx = idxs.get(k);
                    StudyDatabaseHelper.Lesson l = lessons.get(lessonIdx);
                    Integer st = statusMap.get(currentSubject + "|" + l.title);
                    int status = (st == null) ? 0 : st;
                    boolean isCurrent = (lessonIdx == selectedLessonIdx);

                    String icon = status == 2 ? "✅" : (status == 1 ? "📖" : "⬜");
                    String prefix = (k == idxs.size() - 1) ? "   └─ " : "   ├─ ";
                    Button nodeBtn = new Button(this);
                    nodeBtn.setText(prefix + icon + (isCurrent ? " 📍 " : " ") + l.title);
                    nodeBtn.setAllCaps(false);
                    nodeBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    nodeBtn.setTextSize(12);
                    nodeBtn.setTextColor(Color.parseColor(
                            status == 2 ? "#166534" : (isCurrent ? "#1D4ED8" : "#334155")));
                    nodeBtn.setBackgroundDrawable(makeCardBg(
                            isCurrent ? "#DBEAFE" : (status == 2 ? "#DCFCE7" : "#FFFFFF"),
                            isCurrent ? "#2563EB" : "#E2E8F0"));
                    nodeBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
                    LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    nLp.setMargins(dp(4), dp(2), 0, dp(2));
                    nodeBtn.setOnClickListener(v -> {
                        selectedLessonIdx = lessonIdx;
                        showMindMap = false;
                        lessonChallengeMode = false;
                        refreshLeftPanel();
                    });
                    branchBox.addView(nodeBtn, nLp);
                }
                treeBox.addView(branchBox, bLp);
            }
        }

        scroll.addView(treeBox);
        leftContentContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void renderLessonMathExamples(LinearLayout contentBox, StudyDatabaseHelper.Lesson lesson) {
        List<StudyDatabaseHelper.MathProblem> related = dbHelper.getRelatedMathProblems(lesson.title, lesson.unit, 2);
        if (related.isEmpty()) return;
        List<StudyDatabaseHelper.MathProblem> allMath = dbHelper.getAllMathProblems();

        TextView tvHeader = new TextView(this);
        tvHeader.setText("🧮 本課對照分步例題（可帶入右側草稿紙手寫驗算）");
        tvHeader.setTextSize(14);
        tvHeader.setTypeface(null, Typeface.BOLD);
        tvHeader.setTextColor(Color.parseColor("#7C3AED"));
        tvHeader.setPadding(0, dp(14), 0, dp(6));
        contentBox.addView(tvHeader);

        for (final StudyDatabaseHelper.MathProblem m : related) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundDrawable(makeCardBg("#F5F3FF", "#DDD6FE"));
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.setMargins(0, 0, 0, dp(8));

            TextView tvQ = new TextView(this);
            tvQ.setText("【" + m.topic + "】" + m.question);
            tvQ.setTextSize(13);
            tvQ.setTypeface(null, Typeface.BOLD);
            tvQ.setTextColor(Color.parseColor("#4C1D95"));
            card.addView(tvQ);

            TextView tvSteps = new TextView(this);
            tvSteps.setText("💡 思路：" + m.hint1 + "\n📐 演算步驟：\n" + m.solution + "\n✅ 答案：" + m.answer);
            tvSteps.setTextSize(12);
            tvSteps.setLineSpacing(dp(2), 1.1f);
            tvSteps.setTextColor(Color.parseColor("#334155"));
            tvSteps.setPadding(0, dp(4), 0, dp(6));
            card.addView(tvSteps);

            Button btnPracticeRight = makeActionBtn("📐 帶入右側草稿紙練習此題", "#6D28D9");
            btnPracticeRight.setOnClickListener(v -> {
                for (int idx = 0; idx < allMath.size(); idx++) {
                    if (allMath.get(idx).id == m.id) {
                        selectedMathIdx = idx;
                        break;
                    }
                }
                mathHintStep = 0;
                mathUserAnswer = "";
                mathCheckState = 0;
                currentRightTool = "math";
                rightFullScreen = false;
                applySplitLayout();
                refreshRightPanel();
            });
            card.addView(btnPracticeRight);
            contentBox.addView(card, cLp);
        }
    }

    private void renderLessonVocabSection(LinearLayout contentBox, StudyDatabaseHelper.Lesson lesson) {
        List<StudyDatabaseHelper.VocabEntry> vocabs = dbHelper.getVocabForLesson(
                lesson.grade, lesson.content, lesson.keyPoints, 6);
        if (vocabs.isEmpty()) return;

        TextView tvVocabHeader = new TextView(this);
        tvVocabHeader.setText("📘 本課必學單字與雙語例句（點擊發音，學完即可應戰測驗）");
        tvVocabHeader.setTextSize(14);
        tvVocabHeader.setTypeface(null, Typeface.BOLD);
        tvVocabHeader.setTextColor(Color.parseColor("#1D4ED8"));
        tvVocabHeader.setPadding(0, dp(14), 0, dp(6));
        contentBox.addView(tvVocabHeader);

        for (final StudyDatabaseHelper.VocabEntry v : vocabs) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundDrawable(makeCardBg("#EFF6FF", "#BFDBFE"));
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.setMargins(0, 0, 0, dp(6));

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvWord = new TextView(this);
            tvWord.setText(v.word + "  " + (v.phonetic == null ? "" : v.phonetic)
                    + "  [" + (v.pos == null ? "" : v.pos) + "]  " + v.meaningZh);
            tvWord.setTextSize(13);
            tvWord.setTypeface(null, Typeface.BOLD);
            tvWord.setTextColor(Color.parseColor("#1E3A8A"));
            topRow.addView(tvWord, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnSpeakW = makeActionBtn("🔊 單字", "#0284C7");
            btnSpeakW.setOnClickListener(view -> speakEnglish(v.word));
            topRow.addView(btnSpeakW);
            card.addView(topRow);

            if (v.exampleEn != null && !v.exampleEn.isEmpty()) {
                LinearLayout exRow = new LinearLayout(this);
                exRow.setOrientation(LinearLayout.HORIZONTAL);
                exRow.setGravity(Gravity.CENTER_VERTICAL);
                exRow.setPadding(0, dp(4), 0, 0);

                TextView tvEx = new TextView(this);
                tvEx.setText("例句：" + v.exampleEn + "\n翻譯：" + (v.exampleZh == null ? "" : v.exampleZh));
                tvEx.setTextSize(12);
                tvEx.setTextColor(Color.parseColor("#334155"));
                exRow.addView(tvEx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button btnSpeakEx = makeActionBtn("🔊 例句", "#0F766E");
                btnSpeakEx.setOnClickListener(view -> speakEnglish(v.exampleEn));
                exRow.addView(btnSpeakEx);
                card.addView(exRow);
            }
            contentBox.addView(card, cLp);
        }
    }

    private void startLessonChallenge(StudyDatabaseHelper.Lesson lesson, boolean resetUsed) {
        if (lesson == null) return;
        if (resetUsed || challengeLesson == null || !lesson.title.equals(challengeLesson.title)) {
            challengeUsedQuizIds.clear();
        }
        challengeLesson = lesson;
        challengeAnswers.clear();
        challengeQuestions.clear();

        if ("英文".equals(lesson.subject)) {
            List<StudyDatabaseHelper.VocabEntry> vocabs = dbHelper.getVocabForLesson(
                    lesson.grade, lesson.content, lesson.keyPoints, 6);
            for (StudyDatabaseHelper.VocabEntry v : vocabs) {
                long vid = -Math.abs((long) v.word.hashCode()) - 1L;
                if (!challengeUsedQuizIds.contains(vid)) {
                    StudyDatabaseHelper.QuizQuestion vq = dbHelper.buildVocabQuizFromEntry(v, lesson.grade);
                    if (vq != null) {
                        challengeQuestions.add(vq);
                        challengeUsedQuizIds.add(vq.id);
                        break;
                    }
                }
            }
        }

        int need = 3 - challengeQuestions.size();
        List<StudyDatabaseHelper.QuizQuestion> picked = dbHelper.getRelatedQuizzesForLesson(
                lesson.subject, lesson.grade, lesson.title, lesson.unit, challengeUsedQuizIds, need);
        for (StudyDatabaseHelper.QuizQuestion q : picked) {
            challengeUsedQuizIds.add(q.id);
            challengeQuestions.add(q);
        }
        if (challengeQuestions.isEmpty()) {
            Toast.makeText(this, "此科目尚無對應測驗題目", Toast.LENGTH_SHORT).show();
            return;
        }
        lessonChallengeMode = true;
        showMindMap = false;
        refreshLeftPanel();
    }

    private void renderLessonChallengeView(List<StudyDatabaseHelper.Lesson> lessons) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(4), 0, dp(12));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, dp(8));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("🎯 通關測驗：" + challengeLesson.title);
        tvTitle.setTextSize(15);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(Color.parseColor("#9A3412"));
        headerRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnBack = makeActionBtn("⬅️ 回課文重讀", "#64748B");
        btnBack.setOnClickListener(v -> {
            lessonChallengeMode = false;
            refreshLeftPanel();
        });
        headerRow.addView(btnBack);
        box.addView(headerRow);

        int total = challengeQuestions.size();
        int passNeed = Math.max(1, (total * 2 + 2) / 3); // 3題需對2題

        for (int qi = 0; qi < total; qi++) {
            final int qIdx = qi;
            final StudyDatabaseHelper.QuizQuestion q = challengeQuestions.get(qi);

            LinearLayout qCard = new LinearLayout(this);
            qCard.setOrientation(LinearLayout.VERTICAL);
            qCard.setBackgroundDrawable(makeCardBg("#FFFFFF", "#CBD5E1"));
            qCard.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams qcLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qcLp.setMargins(0, 0, 0, dp(10));

            TextView tvQ = new TextView(this);
            tvQ.setText("第 " + (qi + 1) + " / " + total + " 題（" + q.grade + "）：\n" + q.question);
            tvQ.setTextSize(14);
            tvQ.setTypeface(null, Typeface.BOLD);
            tvQ.setTextColor(Color.parseColor("#0F172A"));
            tvQ.setPadding(0, 0, 0, dp(8));
            qCard.addView(tvQ);

            String chosen = challengeAnswers.get(qIdx);
            boolean answered = (chosen != null);

            String[] labels = {"A", "B", "C", "D"};
            String[] opts = {q.optA, q.optB, q.optC, q.optD};
            for (int oi = 0; oi < 4; oi++) {
                final String choice = labels[oi];
                Button ob = new Button(this);
                ob.setText(choice + ". " + opts[oi]);
                ob.setAllCaps(false);
                ob.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                ob.setTextSize(13);

                String bg = "#F8FAFC";
                String border = "#CBD5E1";
                String tc = "#1E293B";
                if (answered) {
                    boolean isCorrectOpt = choice.equalsIgnoreCase(q.correctOpt);
                    boolean isChosen = choice.equalsIgnoreCase(chosen);
                    if (isCorrectOpt) {
                        bg = "#DCFCE7";
                        border = "#16A34A";
                        tc = "#166534";
                    } else if (isChosen) {
                        bg = "#FEE2E2";
                        border = "#DC2626";
                        tc = "#991B1B";
                    }
                }
                ob.setTextColor(Color.parseColor(tc));
                ob.setBackgroundDrawable(makeCardBg(bg, border));
                ob.setPadding(dp(10), dp(8), dp(10), dp(8));
                ob.setEnabled(!answered);
                LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                oLp.setMargins(0, 0, 0, dp(5));
                ob.setOnClickListener(v -> {
                    boolean isRight = choice.equalsIgnoreCase(q.correctOpt);
                    challengeAnswers.put(qIdx, choice);
                    dbHelper.recordStudyActivity(currentSubject, "單元通關測驗", q.question, 0, isRight ? 1 : 0);
                    refreshLeftPanel();
                });
                qCard.addView(ob, oLp);
            }

            if (answered) {
                boolean isRight = chosen.equalsIgnoreCase(q.correctOpt);
                TextView tvExp = new TextView(this);
                tvExp.setText((isRight ? "✅ 答對了！\n" : "❌ 答錯了，正確答案是 " + q.correctOpt + "。\n")
                        + "【解析】" + q.explanation);
                tvExp.setTextSize(13);
                tvExp.setTextColor(Color.parseColor(isRight ? "#166534" : "#991B1B"));
                tvExp.setBackgroundDrawable(makeRoundBg(isRight ? "#F0FDF4" : "#FEF2F2", 6));
                tvExp.setPadding(dp(10), dp(8), dp(10), dp(8));
                qCard.addView(tvExp);
            }
            box.addView(qCard, qcLp);
        }

        // 若全數作答完畢，顯示結算與補考/通關按鈕
        if (challengeAnswers.size() == total) {
            int correctCount = 0;
            for (int qi = 0; qi < total; qi++) {
                String ch = challengeAnswers.get(qi);
                if (ch != null && ch.equalsIgnoreCase(challengeQuestions.get(qi).correctOpt)) {
                    correctCount++;
                }
            }
            boolean passed = (correctCount >= passNeed);

            LinearLayout resCard = new LinearLayout(this);
            resCard.setOrientation(LinearLayout.VERTICAL);
            resCard.setBackgroundDrawable(makeCardBg(passed ? "#DCFCE7" : "#FEE2E2", passed ? "#16A34A" : "#DC2626"));
            resCard.setPadding(dp(12), dp(12), dp(12), dp(12));

            TextView tvRes = new TextView(this);
            tvRes.setTextSize(14);
            tvRes.setTypeface(null, Typeface.BOLD);
            if (passed) {
                boolean firstPass = dbHelper.markLessonPassed(
                        challengeLesson.subject, challengeLesson.grade, challengeLesson.title, correctCount, total);
                if (firstPass) {
                    grantXp(30, true, "通關單元：" + challengeLesson.title);
                    tvRes.setText("🎉 恭喜通關！答對 " + correctCount + " / " + total + " 題，首次通關獲得 +30 XP！");
                } else {
                    tvRes.setText("✅ 複習通過！答對 " + correctCount + " / " + total + " 題，觀念很穩固！");
                }
                tvRes.setTextColor(Color.parseColor("#166534"));
            } else {
                dbHelper.recordLessonQuizAttempt(
                        challengeLesson.subject, challengeLesson.grade, challengeLesson.title, correctCount, total);
                tvRes.setText("💪 尚未通關（答對 " + correctCount + " / " + total + " 題，需答對 " + passNeed
                        + " 題以上才給予積分）。\n請先看完上方錯題解析，再挑戰一組新的相關試題！");
                tvRes.setTextColor(Color.parseColor("#991B1B"));
            }
            resCard.addView(tvRes);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setPadding(0, dp(10), 0, 0);

            if (passed) {
                Button btnNextLesson = makeActionBtn("➡️ 前往下一課", "#16A34A");
                btnNextLesson.setOnClickListener(v -> {
                    lessonChallengeMode = false;
                    selectedLessonIdx = (selectedLessonIdx + 1) % lessons.size();
                    refreshLeftPanel();
                });
                btnRow.addView(btnNextLesson);

                Button btnMap = makeActionBtn("🗺️ 回課程樹狀圖", "#0F766E");
                ((LinearLayout.LayoutParams) btnMap.getLayoutParams()).setMargins(dp(8), 0, 0, 0);
                btnMap.setOnClickListener(v -> {
                    lessonChallengeMode = false;
                    showMindMap = true;
                    refreshLeftPanel();
                });
                btnRow.addView(btnMap);
            } else {
                Button btnRetryNew = makeActionBtn("🔄 看完解析了，挑戰 3 題新的相關試題", "#EA580C");
                btnRetryNew.setOnClickListener(v -> startLessonChallenge(challengeLesson, false));
                btnRow.addView(btnRetryNew);
            }
            resCard.addView(btnRow);
            box.addView(resCard);
        }

        scroll.addView(box);
        leftContentContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void renderQuizView() {
        List<StudyDatabaseHelper.QuizQuestion> list = examQuizMode
                ? dbHelper.getExamQuizBySubject(currentSubject)
                : dbHelper.getQuizBySubjectAndGrade(currentSubject, currentGrade);
        StudyDatabaseHelper.QuizQuestion q = null;
        if (vocabQuizMode && "英文".equals(currentSubject)) {
            q = dbHelper.generateRandomVocabQuiz();
        } else if (!list.isEmpty()) {
            if (selectedQuizIdx >= list.size()) selectedQuizIdx = 0;
            q = list.get(selectedQuizIdx);
        }

        if (q == null) {
            TextView empty = new TextView(this);
            empty.setText("目前尚無「" + currentSubject + "（" + currentGrade + "）」測驗題目，請切換「全部」年級查看。");
            empty.setPadding(0, dp(20), 0, 0);
            leftContentContainer.addView(empty);
            return;
        }
        final StudyDatabaseHelper.QuizQuestion activeQ = q;

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, 0);

        // 測驗題庫模式切換：隨堂題庫 / 歷屆學測・分科實戰題庫 / （英文）7000單字
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setPadding(0, 0, 0, dp(8));
        Button btnNormal = makeTabBtn("📝 單元測驗題庫", !examQuizMode && !vocabQuizMode);
        btnNormal.setOnClickListener(v -> { examQuizMode = false; vocabQuizMode = false; selectedQuizIdx = 0; refreshLeftPanel(); });
        modeBar.addView(btnNormal);

        Button btnExam = makeTabBtn("📜 歷屆學測／分科題庫", examQuizMode && !vocabQuizMode);
        ((LinearLayout.LayoutParams) btnExam.getLayoutParams()).setMargins(dp(6), 0, 0, 0);
        btnExam.setOnClickListener(v -> { examQuizMode = true; vocabQuizMode = false; selectedQuizIdx = 0; refreshLeftPanel(); });
        modeBar.addView(btnExam);

        if ("英文".equals(currentSubject)) {
            Button btnVocab = makeTabBtn("🎯 7000 單字", vocabQuizMode);
            ((LinearLayout.LayoutParams) btnVocab.getLayoutParams()).setMargins(dp(6), 0, 0, 0);
            btnVocab.setOnClickListener(v -> { vocabQuizMode = true; examQuizMode = false; refreshLeftPanel(); });
            modeBar.addView(btnVocab);
        }
        box.addView(modeBar);

        TextView tvProgress = new TextView(this);
        tvProgress.setText(vocabQuizMode && "英文".equals(currentSubject)
                ? "隨機出題模式（5,479 字庫）"
                : "第 " + (selectedQuizIdx + 1) + " / " + list.size() + " 題（" + currentSubject + "・" + q.grade + "）");
        tvProgress.setTextSize(13);
        tvProgress.setTextColor(Color.parseColor("#64748B"));
        box.addView(tvProgress);

        TextView tvQuestion = new TextView(this);
        tvQuestion.setText(q.question);
        tvQuestion.setTextSize(16);
        tvQuestion.setTypeface(null, Typeface.BOLD);
        tvQuestion.setTextColor(Color.parseColor("#0F172A"));
        tvQuestion.setPadding(0, dp(8), 0, dp(12));
        box.addView(tvQuestion);

        if ("英文".equals(currentSubject)) {
            Button btnSpeakQ = makeActionBtn("🔊 朗讀英文題目", "#0369A1");
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            spLp.setMargins(0, 0, 0, dp(10));
            btnSpeakQ.setOnClickListener(v -> speakEnglish(extractEnglishForTts(activeQ.question)));
            box.addView(btnSpeakQ, spLp);
        }

        final TextView tvFeedback = new TextView(this);
        tvFeedback.setTextSize(14);
        tvFeedback.setPadding(dp(12), dp(10), dp(12), dp(10));
        tvFeedback.setVisibility(View.GONE);

        final Button btnRelatedRetry = makeActionBtn("🔄 看完解析了，挑戰相關新題", "#EA580C");
        btnRelatedRetry.setVisibility(View.GONE);

        String[] labels = {"A", "B", "C", "D"};
        String[] opts = {q.optA, q.optB, q.optC, q.optD};
        for (int i = 0; i < 4; i++) {
            final String choice = labels[i];
            Button optBtn = new Button(this);
            optBtn.setText(choice + ". " + opts[i]);
            optBtn.setAllCaps(false);
            optBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            optBtn.setTextSize(14);
            optBtn.setTextColor(Color.parseColor("#1E293B"));
            optBtn.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
            optBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, dp(8));
            optBtn.setOnClickListener(v -> {
                boolean isRight = choice.equalsIgnoreCase(activeQ.correctOpt);
                dbHelper.recordStudyActivity(currentSubject, "隨堂測驗", activeQ.question, 0, isRight ? 1 : 0);
                // 只有答對才給分，答錯不給分並顯示解析與相關題重測
                if (isRight && !activeQ.question.equals(lastRewardedQuizQ)) {
                    lastRewardedQuizQ = activeQ.question;
                    grantXp(10, true, "測驗答對");
                }
                tvFeedback.setVisibility(View.VISIBLE);
                tvFeedback.setBackgroundDrawable(makeRoundBg(isRight ? "#DCFCE7" : "#FEE2E2", 8));
                tvFeedback.setTextColor(Color.parseColor(isRight ? "#166534" : "#991B1B"));
                tvFeedback.setText((isRight ? "✅ 答對了！(+10 XP)\n" : "❌ 答錯了（不給分），正確答案是 " + activeQ.correctOpt + "。\n")
                        + "【解析】" + activeQ.explanation);
                if (!isRight && !vocabQuizMode && list.size() > 1) {
                    btnRelatedRetry.setVisibility(View.VISIBLE);
                }
            });
            box.addView(optBtn, lp);
        }

        box.addView(tvFeedback);

        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        rLp.setMargins(0, dp(8), 0, 0);
        btnRelatedRetry.setOnClickListener(v -> {
            if (!list.isEmpty()) {
                selectedQuizIdx = (selectedQuizIdx + 1 + new Random().nextInt(Math.max(1, list.size() - 1))) % list.size();
            }
            refreshLeftPanel();
        });
        box.addView(btnRelatedRetry, rLp);

        if (vocabQuizMode && "英文".equals(currentSubject) || list.size() > 1) {
            Button btnNext = makeTabBtn("下一題 ➡️", true);
            LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            nLp.setMargins(0, dp(10), 0, 0);
            btnNext.setOnClickListener(v -> {
                if (!vocabQuizMode && !list.isEmpty()) {
                    selectedQuizIdx = (selectedQuizIdx + 1) % list.size();
                }
                refreshLeftPanel();
            });
            box.addView(btnNext, nLp);
        }

        scroll.addView(box);
        leftContentContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    // ==================== 右側：翻譯、數學解題教學與 AI 助教 ====================

    private void applySplitLayout() {
        if (leftContentContainer == null || rightToolContainer == null || splitHandle == null) return;
        LinearLayout.LayoutParams leftLp = (LinearLayout.LayoutParams) leftContentContainer.getLayoutParams();
        LinearLayout.LayoutParams rightLp = (LinearLayout.LayoutParams) rightToolContainer.getLayoutParams();
        if (rightFullScreen) {
            if (topBar != null) topBar.setVisibility(View.GONE);
            if (bodyLayout != null) bodyLayout.setPadding(dp(4), dp(4), dp(4), dp(4));
            leftContentContainer.setVisibility(View.GONE);
            splitHandle.setVisibility(View.GONE);
            rightLp.weight = 100f;
        } else {
            if (topBar != null) topBar.setVisibility(View.VISIBLE);
            if (bodyLayout != null) bodyLayout.setPadding(dp(10), dp(10), dp(10), dp(10));
            leftContentContainer.setVisibility(View.VISIBLE);
            splitHandle.setVisibility(View.VISIBLE);
            leftLp.weight = leftSplitWeight;
            rightLp.weight = 100f - leftSplitWeight;
        }
        leftContentContainer.setLayoutParams(leftLp);
        rightToolContainer.setLayoutParams(rightLp);
    }

    private void refreshRightPanel() {
        rightToolContainer.removeAllViews();

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout toolTabs = new LinearLayout(this);
        toolTabs.setOrientation(LinearLayout.HORIZONTAL);
        toolTabs.setPadding(0, 0, 0, dp(8));

        Button t1 = makeTabBtn("🔤 翻譯", "translate".equals(currentRightTool));
        t1.setOnClickListener(v -> {
            currentRightTool = "translate";
            rightFullScreen = false;
            applySplitLayout();
            refreshRightPanel();
        });
        toolTabs.addView(t1);

        Button t2 = makeTabBtn("📐 數學解題", "math".equals(currentRightTool));
        ((LinearLayout.LayoutParams) t2.getLayoutParams()).setMargins(dp(4), 0, dp(4), 0);
        t2.setOnClickListener(v -> {
            currentRightTool = "math";
            rightFullScreen = false;
            applySplitLayout();
            refreshRightPanel();
        });
        toolTabs.addView(t2);

        Button t3 = makeTabBtn("🤖 AI 助教", "ai".equals(currentRightTool));
        ((LinearLayout.LayoutParams) t3.getLayoutParams()).setMargins(0, 0, dp(4), 0);
        t3.setOnClickListener(v -> {
            currentRightTool = "ai";
            rightFullScreen = false;
            applySplitLayout();
            refreshRightPanel();
        });
        toolTabs.addView(t3);

        Button t4 = makeTabBtn("🌐 均一/酷課雲", "portal".equals(currentRightTool));
        t4.setOnClickListener(v -> {
            currentRightTool = "portal";
            rightFullScreen = true;
            applySplitLayout();
            refreshRightPanel();
        });
        toolTabs.addView(t4);

        Button btnExpand = makeActionBtn(rightFullScreen ? "◧ 恢復雙欄" : "⛶ 全螢幕", rightFullScreen ? "#475569" : "#0F766E");
        btnExpand.setTextSize(12);
        ((LinearLayout.LayoutParams) btnExpand.getLayoutParams()).setMargins(dp(6), 0, 0, 0);
        btnExpand.setOnClickListener(v -> {
            rightFullScreen = !rightFullScreen;
            applySplitLayout();
            refreshRightPanel();
        });
        toolTabs.addView(btnExpand);

        tabScroll.addView(toolTabs);
        if (!(rightFullScreen && "portal".equals(currentRightTool))) {
            rightToolContainer.addView(tabScroll);
        }

        if ("translate".equals(currentRightTool)) {
            renderTranslateTool();
        } else if ("math".equals(currentRightTool)) {
            renderMathTutorTool();
        } else if ("ai".equals(currentRightTool)) {
            renderAiTutorTool();
        } else {
            renderPortalTool();
        }
    }

    private void renderTranslateTool() {
        final EditText etInput = new EditText(this);
        etInput.setHint("輸入英文單字（離線字典）或句子（AI 語境翻譯）");
        etInput.setTextSize(14);
        etInput.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
        etInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        etInput.setMaxLines(3);
        rightToolContainer.addView(etInput);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(8), 0, dp(8));

        Button btnOffline = makeActionBtn("📖 離線字典", "#0F766E");
        Button btnSpeakInput = makeActionBtn("🔊 朗讀", "#0369A1");
        ((LinearLayout.LayoutParams) btnSpeakInput.getLayoutParams()).setMargins(dp(6), 0, 0, 0);
        final Button btnRate = makeActionBtn(ttsSpeechRate < 0.9f ? "🐢 0.75x" : "⚡ 1.0x", "#475569");
        ((LinearLayout.LayoutParams) btnRate.getLayoutParams()).setMargins(dp(6), 0, 0, 0);
        Button btnAiTrans = makeActionBtn("🤖 AI 解析", "#2563EB");
        ((LinearLayout.LayoutParams) btnAiTrans.getLayoutParams()).setMargins(dp(6), 0, 0, 0);

        btnRow.addView(btnOffline);
        btnRow.addView(btnSpeakInput);
        btnRow.addView(btnRate);
        btnRow.addView(btnAiTrans);
        rightToolContainer.addView(btnRow);

        ScrollView scroll = new ScrollView(this);
        final LinearLayout resultBox = new LinearLayout(this);
        resultBox.setOrientation(LinearLayout.VERTICAL);

        final TextView tvOut = new TextView(this);
        tvOut.setText("提示：無網路時可查詢內建高中核心單字庫（例如：analyze, hypothesis, sustainable, phenomenon），或輸入任何英文單字/例句點擊「🔊 朗讀」聽標準發音。");
        tvOut.setTextSize(14);
        tvOut.setLineSpacing(dp(3), 1.15f);
        tvOut.setTextColor(Color.parseColor("#334155"));
        tvOut.setBackgroundDrawable(makeRoundBg("#F8FAFC", 8));
        tvOut.setPadding(dp(12), dp(12), dp(12), dp(12));
        tvOut.setTextIsSelectable(true);
        resultBox.addView(tvOut);
        scroll.addView(resultBox);
        rightToolContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        btnSpeakInput.setOnClickListener(v -> {
            String q = etInput.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "請先輸入英文單字、詞組或例句", Toast.LENGTH_SHORT).show();
                return;
            }
            speakEnglish(q);
        });

        btnRate.setOnClickListener(v -> {
            ttsSpeechRate = (ttsSpeechRate < 0.9f) ? 1.0f : 0.75f;
            btnRate.setText(ttsSpeechRate < 0.9f ? "🐢 0.75x" : "⚡ 1.0x");
            Toast.makeText(this, "語速已切換為 " + ttsSpeechRate + "x", Toast.LENGTH_SHORT).show();
        });

        btnOffline.setOnClickListener(v -> {
            String q = etInput.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "請先輸入單字或中文關鍵字", Toast.LENGTH_SHORT).show();
                return;
            }
            resultBox.removeAllViews();
            List<StudyDatabaseHelper.VocabEntry> res = dbHelper.searchVocab(q);
            if (res.isEmpty()) {
                tvOut.setText("離線字典查無「" + q + "」。\n若已連線且管理員已設定代理端點，可點擊「🤖 AI 解析」。");
                resultBox.addView(tvOut);
                return;
            }
            for (final StudyDatabaseHelper.VocabEntry entry : res) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundDrawable(makeRoundBg("#F8FAFC", 8));
                card.setPadding(dp(12), dp(10), dp(12), dp(10));
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.setMargins(0, 0, 0, dp(8));

                TextView tvEntry = new TextView(this);
                StringBuilder sb = new StringBuilder();
                sb.append("【").append(entry.word).append("】 ").append(entry.pos)
                        .append(" ").append(entry.phonetic).append("\n")
                        .append("釋義：").append(entry.meaningZh);
                if (!entry.exampleEn.isEmpty()) {
                    sb.append("\n例句：").append(entry.exampleEn);
                }
                if (!entry.exampleZh.isEmpty()) {
                    sb.append("\n翻譯：").append(entry.exampleZh);
                }
                tvEntry.setText(sb.toString());
                tvEntry.setTextSize(14);
                tvEntry.setLineSpacing(dp(3), 1.15f);
                tvEntry.setTextColor(Color.parseColor("#1E293B"));
                tvEntry.setTextIsSelectable(true);
                card.addView(tvEntry);

                LinearLayout speakRow = new LinearLayout(this);
                speakRow.setOrientation(LinearLayout.HORIZONTAL);
                speakRow.setPadding(0, dp(6), 0, 0);
                Button btnSayWord = makeActionBtn("🔊 唸單字", "#0369A1");
                btnSayWord.setOnClickListener(sv -> speakEnglish(entry.word));
                speakRow.addView(btnSayWord);

                if (!entry.exampleEn.isEmpty()) {
                    Button btnSayEx = makeActionBtn("🔊 唸例句", "#0F766E");
                    ((LinearLayout.LayoutParams) btnSayEx.getLayoutParams()).setMargins(dp(8), 0, 0, 0);
                    btnSayEx.setOnClickListener(sv -> speakEnglish(entry.exampleEn));
                    speakRow.addView(btnSayEx);
                }
                card.addView(speakRow);
                resultBox.addView(card, cLp);
            }
        });

        btnAiTrans.setOnClickListener(v -> {
            String q = etInput.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "請先輸入欲翻譯的單字或句子", Toast.LENGTH_SHORT).show();
                return;
            }
            resultBox.removeAllViews();
            resultBox.addView(tvOut);
            runAiRequest("translate", currentSubject, q, tvOut);
        });
    }

    private void renderMathTutorTool() {
        List<StudyDatabaseHelper.MathProblem> problems = dbHelper.getAllMathProblems();
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        if (!problems.isEmpty()) {
            if (selectedMathIdx >= problems.size()) selectedMathIdx = 0;
            StudyDatabaseHelper.MathProblem mp = problems.get(selectedMathIdx);

            LinearLayout headerRow = new LinearLayout(this);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvTopic = new TextView(this);
            tvTopic.setText("例題 " + (selectedMathIdx + 1) + "/" + problems.size() + "｜" + mp.topic);
            tvTopic.setTextSize(13);
            tvTopic.setTypeface(null, Typeface.BOLD);
            tvTopic.setTextColor(Color.parseColor("#1D4ED8"));
            headerRow.addView(tvTopic, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnSwitch = makeTabBtn("換下一題 ➡️", false);
            btnSwitch.setOnClickListener(v -> {
                selectedMathIdx = (selectedMathIdx + 1) % problems.size();
                mathHintStep = 0;
                mathUserAnswer = "";
                mathCheckState = 0;
                refreshRightPanel();
            });
            headerRow.addView(btnSwitch);
            box.addView(headerRow);

            TextView tvQ = new TextView(this);
            tvQ.setText(mp.question);
            tvQ.setTextSize(15);
            tvQ.setTextColor(Color.parseColor("#0F172A"));
            tvQ.setBackgroundDrawable(makeRoundBg("#EFF6FF", 8));
            tvQ.setPadding(dp(10), dp(10), dp(10), dp(10));
            LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qLp.setMargins(0, dp(6), 0, dp(8));
            box.addView(tvQ, qLp);

            // 先自己算再核對答案列
            LinearLayout ansRow = new LinearLayout(this);
            ansRow.setOrientation(LinearLayout.HORIZONTAL);
            ansRow.setGravity(Gravity.CENTER_VERTICAL);
            ansRow.setPadding(0, 0, 0, dp(8));

            final EditText etAns = new EditText(this);
            etAns.setHint("✍️ 先自己算，輸入答案核對（如 230、3/5、y=3x-1）");
            etAns.setText(mathUserAnswer);
            etAns.setSingleLine(true);
            etAns.setTextSize(13);
            etAns.setBackgroundDrawable(makeCardBg("#FFFFFF", "#94A3B8"));
            etAns.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            aLp.setMargins(0, 0, dp(6), 0);
            ansRow.addView(etAns, aLp);

            Button btnCheckAns = makeActionBtn("✅ 核對答案", "#16A34A");
            btnCheckAns.setOnClickListener(v -> {
                String input = etAns.getText().toString().trim();
                if (input.isEmpty()) {
                    Toast.makeText(this, "請先在左側欄位輸入你算出來的答案", Toast.LENGTH_SHORT).show();
                    return;
                }
                mathUserAnswer = input;
                boolean right = isMathAnswerMatch(input, mp.answer);
                mathCheckState = right ? 1 : -1;
                dbHelper.recordStudyActivity("數學", "數學解題核對", mp.question + " [作答:" + input + "]", 0, right ? 1 : 0);
                if (right) {
                    if (mathHintStep < 3) {
                        mathHintStep = 3; // 答對後順便展開完整步驟供對照
                    }
                    if (!mp.question.equals(lastRewardedMathQ)) {
                        lastRewardedMathQ = mp.question;
                        grantXp(20, true, "數學親自解題答對");
                    }
                }
                refreshRightPanel();
            });
            ansRow.addView(btnCheckAns);
            box.addView(ansRow);

            if (mathCheckState != 0) {
                TextView tvCheckRes = new TextView(this);
                tvCheckRes.setTextSize(13);
                tvCheckRes.setPadding(dp(10), dp(8), dp(10), dp(8));
                LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                crLp.setMargins(0, 0, 0, dp(8));
                if (mathCheckState == 1) {
                    tvCheckRes.setBackgroundDrawable(makeRoundBg("#DCFCE7", 8));
                    tvCheckRes.setTextColor(Color.parseColor("#166534"));
                    tvCheckRes.setText("🎉 太棒了！答案正確（標準答案：" + mp.answer + "）！下方可對照完整推導步驟。");
                } else {
                    tvCheckRes.setBackgroundDrawable(makeRoundBg("#FEE2E2", 8));
                    tvCheckRes.setTextColor(Color.parseColor("#991B1B"));
                    String guide;
                    if (mathHintStep == 0) {
                        guide = "建議先點擊下方「💡 提示 1」檢視解題方向，再重算一次！";
                    } else if (mathHintStep == 1) {
                        guide = "看過提示 1 還是卡住嗎？可再點擊「💡 提示 2」確認關鍵步驟後重算！";
                    } else {
                        guide = "已經嘗試過兩階段提示，可點擊「📝 完整詳解」對照一步步推導找出問題。";
                    }
                    tvCheckRes.setText("❌ 答案「" + mathUserAnswer + "」不太對喔（先別急著看詳解）\n" + guide);
                }
                box.addView(tvCheckRes, crLp);
            }

            // 分步引導按鈕列（單純看詳解不直接給分，須自己算出答案核對正確才給分）
            LinearLayout stepBtns = new LinearLayout(this);
            stepBtns.setOrientation(LinearLayout.HORIZONTAL);
            Button bH1 = makeTabBtn("💡 提示 1", mathHintStep >= 1);
            Button bH2 = makeTabBtn("💡 提示 2", mathHintStep >= 2);
            Button bSol = makeTabBtn("📝 完整詳解", mathHintStep >= 3);
            ((LinearLayout.LayoutParams) bH2.getLayoutParams()).setMargins(dp(6), 0, dp(6), 0);
            bH1.setOnClickListener(v -> { mathHintStep = Math.max(mathHintStep, 1); refreshRightPanel(); });
            bH2.setOnClickListener(v -> { mathHintStep = Math.max(mathHintStep, 2); refreshRightPanel(); });
            bSol.setOnClickListener(v -> { mathHintStep = 3; refreshRightPanel(); });
            stepBtns.addView(bH1);
            stepBtns.addView(bH2);
            stepBtns.addView(bSol);
            box.addView(stepBtns);

            if (mathHintStep >= 1) {
                StringBuilder sb = new StringBuilder();
                sb.append(mp.hint1);
                if (mathHintStep >= 2) sb.append("\n\n").append(mp.hint2);
                if (mathHintStep >= 3) {
                    sb.append("\n\n【完整推導】\n").append(mp.solution)
                            .append("\n\n✅ 答案：").append(mp.answer);
                }
                TextView tvHintOut = new TextView(this);
                tvHintOut.setText(sb.toString());
                tvHintOut.setTextSize(14);
                tvHintOut.setTextColor(Color.parseColor("#1E293B"));
                tvHintOut.setBackgroundDrawable(makeRoundBg("#FEFCE8", 8));
                tvHintOut.setPadding(dp(10), dp(10), dp(10), dp(10));
                LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hLp.setMargins(0, dp(8), 0, dp(8));
                box.addView(tvHintOut, hLp);
            }
        }

        // 手寫算式草稿區
        LinearLayout padHeader = new LinearLayout(this);
        padHeader.setOrientation(LinearLayout.HORIZONTAL);
        padHeader.setGravity(Gravity.CENTER_VERTICAL);
        padHeader.setPadding(0, dp(8), 0, dp(4));

        TextView tvPad = new TextView(this);
        tvPad.setText("✏️ 算式手寫草稿紙");
        tvPad.setTextSize(13);
        tvPad.setTypeface(null, Typeface.BOLD);
        tvPad.setTextColor(Color.parseColor("#475569"));
        padHeader.addView(tvPad, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ScratchpadView scratchpad = new ScratchpadView(this);
        Button btnClearPad = makeTabBtn("清除草稿", false);
        btnClearPad.setOnClickListener(v -> scratchpad.clear());
        padHeader.addView(btnClearPad);
        box.addView(padHeader);

        scratchpad.setBackgroundDrawable(makeCardBg("#FFFFFF", "#CBD5E1"));
        box.addView(scratchpad, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(160)));

        // AI 自訂數學題目求解
        final EditText etMathAi = new EditText(this);
        etMathAi.setHint("或輸入其他數學題目，讓 AI 分步引導教學...");
        etMathAi.setTextSize(13);
        etMathAi.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
        etMathAi.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.setMargins(0, dp(10), 0, dp(6));
        box.addView(etMathAi, etLp);

        Button btnAskMathAi = makeActionBtn("🤖 請 AI 分步講解這題", "#2563EB");
        box.addView(btnAskMathAi);

        final TextView tvMathAiOut = new TextView(this);
        tvMathAiOut.setTextSize(13);
        tvMathAiOut.setTextColor(Color.parseColor("#1E293B"));
        tvMathAiOut.setPadding(dp(8), dp(8), dp(8), dp(8));
        tvMathAiOut.setVisibility(View.GONE);
        box.addView(tvMathAiOut);

        btnAskMathAi.setOnClickListener(v -> {
            String q = etMathAi.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "請先輸入數學題目", Toast.LENGTH_SHORT).show();
                return;
            }
            tvMathAiOut.setVisibility(View.VISIBLE);
            runAiRequest("math_step", "數學", q, tvMathAiOut);
        });

        scroll.addView(box);
        rightToolContainer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void renderAiTutorTool() {
        TextView tvNotice = new TextView(this);
        tvNotice.setText("🛡️ AI 課業助教（僅限高中 10 科課業輔導，已封鎖娛樂與外部網站）");
        tvNotice.setTextSize(12);
        tvNotice.setTextColor(Color.parseColor("#0F766E"));
        tvNotice.setBackgroundDrawable(makeRoundBg("#F0FDFA", 6));
        tvNotice.setPadding(dp(10), dp(8), dp(10), dp(8));
        rightToolContainer.addView(tvNotice);

        final EditText etPrompt = new EditText(this);
        etPrompt.setHint("向 AI 詢問「" + currentSubject + "」課業問題...");
        etPrompt.setTextSize(14);
        etPrompt.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
        etPrompt.setPadding(dp(10), dp(8), dp(10), dp(8));
        etPrompt.setMaxLines(4);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.setMargins(0, dp(8), 0, dp(8));
        rightToolContainer.addView(etPrompt, etLp);

        Button btnAsk = makeActionBtn("📤 送出課業提問 (" + currentSubject + ")", "#2563EB");
        rightToolContainer.addView(btnAsk);

        ScrollView scroll = new ScrollView(this);
        final TextView tvReply = new TextView(this);
        tvReply.setText("AI 助教回覆將顯示於此。\n若目前無網路或未設定雲端端點，請切換至「國文/英文/地科/數學」離線教材與「離線字典」。");
        tvReply.setTextSize(14);
        tvReply.setLineSpacing(dp(3), 1.15f);
        tvReply.setTextColor(Color.parseColor("#334155"));
        tvReply.setBackgroundDrawable(makeRoundBg("#F8FAFC", 8));
        tvReply.setPadding(dp(12), dp(12), dp(12), dp(12));
        tvReply.setTextIsSelectable(true);
        scroll.addView(tvReply);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scLp.setMargins(0, dp(8), 0, 0);
        rightToolContainer.addView(scroll, scLp);

        btnAsk.setOnClickListener(v -> {
            String q = etPrompt.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "請輸入課業問題", Toast.LENGTH_SHORT).show();
                return;
            }
            runAiRequest("study_qa", currentSubject, q, tvReply);
        });
    }

    private void renderPortalTool() {
        if (!rightFullScreen) {
            TextView tvNotice = new TextView(this);
            tvNotice.setText("🔒 嚴格白名單：僅限均一、酷課雲、三民雲端學院，已封鎖 YouTube 與所有外部網站。");
            tvNotice.setTextSize(11);
            tvNotice.setTextColor(Color.parseColor("#0F766E"));
            tvNotice.setBackgroundDrawable(makeRoundBg("#F0FDFA", 6));
            tvNotice.setPadding(dp(8), dp(6), dp(8), dp(6));
            rightToolContainer.addView(tvNotice);
        }

        HorizontalScrollView navScroll = new HorizontalScrollView(this);
        navScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setPadding(0, dp(2), 0, dp(4));

        final WebView webView = new WebView(this);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setSupportMultipleWindows(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!isWhitelistedLearningUrl(url)) {
                    Toast.makeText(MainActivity.this, "⛔ 已封鎖外部網站（僅限白名單學習平台）", Toast.LENGTH_SHORT).show();
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(
                        "(function(){"
                        + "document.documentElement.style.overflow='auto';"
                        + "document.body.style.overflow='auto';"
                        + "var els=document.querySelectorAll('div,section,aside,header,footer');"
                        + "for(var i=0;i<els.length;i++){"
                        + "  var el=els[i], st=getComputedStyle(el);"
                        + "  if((st.position==='fixed'||st.position==='sticky') && el.offsetHeight>40 && el.offsetHeight<260){"
                        + "    var t=(el.innerText||'').trim();"
                        + "    if(t.indexOf('下載')>=0 && (t.indexOf('App')>=0||t.indexOf('APP')>=0||t.indexOf('行動版')>=0)){"
                        + "      el.style.display='none';"
                        + "    }"
                        + "  }"
                        + "}"
                        + "})();", null);
            }
        });

        Button btnJunyi = makeActionBtn("📘 均一", "#16A34A");
        btnJunyi.setTextSize(12);
        btnJunyi.setOnClickListener(v -> webView.loadUrl("https://www.junyiacademy.org/highschool"));

        Button btnCooc = makeActionBtn("🏛️ 酷課雲", "#0284C7");
        btnCooc.setTextSize(12);
        ((LinearLayout.LayoutParams) btnCooc.getLayoutParams()).setMargins(dp(5), 0, dp(5), 0);
        btnCooc.setOnClickListener(v -> webView.loadUrl("https://cooc.tp.edu.tw/"));

        Button btnSanmin = makeActionBtn("🏫 三民雲端", "#7C3AED");
        btnSanmin.setTextSize(12);
        ((LinearLayout.LayoutParams) btnSanmin.getLayoutParams()).setMargins(0, 0, dp(5), 0);
        btnSanmin.setOnClickListener(v -> webView.loadUrl("https://affairs.kh.edu.tw/8498"));

        Button btnPhet = makeActionBtn("🧪 PhET 實驗", "#EA580C");
        btnPhet.setTextSize(12);
        ((LinearLayout.LayoutParams) btnPhet.getLayoutParams()).setMargins(0, 0, dp(5), 0);
        btnPhet.setOnClickListener(v -> webView.loadUrl("https://phet.colorado.edu/zh_TW/"));

        Button btnBack = makeTabBtn("⬅️", false);
        btnBack.setOnClickListener(v -> {
            if (webView.canGoBack()) webView.goBack();
        });

        Button btnReload = makeTabBtn("🔄", false);
        ((LinearLayout.LayoutParams) btnReload.getLayoutParams()).setMargins(dp(4), 0, dp(4), 0);
        btnReload.setOnClickListener(v -> webView.reload());

        Button btnExitFull = makeActionBtn(rightFullScreen ? "◧ 返回雙欄" : "⛶ 全螢幕", "#475569");
        btnExitFull.setTextSize(12);
        btnExitFull.setOnClickListener(v -> {
            rightFullScreen = !rightFullScreen;
            applySplitLayout();
            refreshRightPanel();
        });

        navBar.addView(btnJunyi);
        navBar.addView(btnCooc);
        navBar.addView(btnSanmin);
        navBar.addView(btnPhet);
        navBar.addView(btnBack);
        navBar.addView(btnReload);
        navBar.addView(btnExitFull);
        navScroll.addView(navBar);
        rightToolContainer.addView(navScroll);

        webView.loadUrl("https://www.junyiacademy.org/highschool");
        rightToolContainer.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /**
     * 嚴格驗證網址是否屬於允許的高中學習平台白名單，杜絕跳轉 YouTube 或其他外部網站。
     */
    private static boolean isWhitelistedLearningUrl(String urlStr) {
        if (urlStr == null) return false;
        try {
            Uri uri = Uri.parse(urlStr);
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase();
            if (host.contains("youtube.com") || host.contains("youtu.be")) {
                return false;
            }
            if (host.equals("affairs.kh.edu.tw")) {
                String path = uri.getPath();
                return path != null && path.startsWith("/8498");
            }
            return host.equals("junyiacademy.org") || host.endsWith(".junyiacademy.org")
                    || host.equals("cooc.tp.edu.tw") || host.endsWith(".cooc.tp.edu.tw")
                    || host.endsWith(".tp.edu.tw")
                    || host.equals("teamslite.com.tw") || host.endsWith(".teamslite.com.tw")
                    || host.equals("teams.com.tw") || host.endsWith(".teams.com.tw")
                    || host.equals("kschool.com.tw") || host.endsWith(".kschool.com.tw")
                    || host.equals("phet.colorado.edu") || host.endsWith(".colorado.edu")
                    || host.equals("oidc.tanet.edu.tw")
                    || host.equals("accounts.google.com");
        } catch (Exception e) {
            return false;
        }
    }

    private void runAiRequest(String mode, String subject, String prompt, TextView targetOut) {
        String endpoint = prefs.getString(KEY_ENDPOINT_URL, "");
        targetOut.setText("⏳ AI 助教思考中...");
        executor.execute(() -> {
            StudyCloudClient.Result res = StudyCloudClient.askAiTutor(endpoint, mode, subject, prompt);
            runOnUiThread(() -> {
                if (res.ok) {
                    targetOut.setText(res.message);
                } else {
                    targetOut.setText("⚠️ " + res.message);
                }
            });
        });
    }

    // ==================== 雲端白名單同步與管理員 PIN 控制 ====================

    private void triggerCloudSync() {
        String syncUrl = prefs.getString(KEY_CURRICULUM_URL, "").trim();
        if (syncUrl.isEmpty()) {
            syncUrl = prefs.getString(KEY_ENDPOINT_URL, "").trim();
        }
        if (syncUrl.isEmpty()) {
            syncUrl = DEFAULT_CURRICULUM_URL;
        }
        if (!StudyCloudClient.isValidHttpsEndpoint(syncUrl)) {
            Toast.makeText(this, "尚未設定 HTTPS 遠端教材網址（GitHub JSON 或 Apps Script），請先由管理員設定", Toast.LENGTH_LONG).show();
            return;
        }
        final String targetUrl = syncUrl;
        Toast.makeText(this, "正在從遠端下載最新教材與題庫...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            StudyCloudClient.Result res = StudyCloudClient.fetchCurriculum(targetUrl);
            int count = (res.ok && res.json != null) ? dbHelper.syncFromCloudJson(res.json) : 0;
            runOnUiThread(() -> {
                if (res.ok) {
                    Toast.makeText(this, "✅ 遠端同步完成，共更新 " + count + " 筆資料", Toast.LENGTH_LONG).show();
                    refreshLeftPanel();
                } else {
                    Toast.makeText(this, "⚠️ " + res.message, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private int getLocalVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    private String getLocalVersionLabel() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return "v" + pi.versionName + " (build " + pi.versionCode + ")";
        } catch (Exception e) {
            return "v1.0";
        }
    }

    private void checkAndPromptAppUpdate(String inputUrl) {
        final String versionUrl = (inputUrl == null || inputUrl.isEmpty()) ? DEFAULT_VERSION_URL : inputUrl;
        if (!StudyCloudClient.isValidHttpsEndpoint(versionUrl)) {
            Toast.makeText(this, "❌ 版本檢查網址僅允許 https:// 開頭", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "正在檢查 GitHub 最新版本...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            StudyCloudClient.Result res = StudyCloudClient.fetchVersionInfo(versionUrl);
            runOnUiThread(() -> {
                if (!res.ok || res.json == null) {
                    Toast.makeText(this, "⚠️ " + res.message, Toast.LENGTH_LONG).show();
                    return;
                }
                JSONObject info = res.json;
                int remoteCode = info.optInt("versionCode", 0);
                String remoteName = info.optString("versionName", "?");
                String apkUrl = info.optString("apkUrl", "").trim();
                String notes = info.optString("releaseNotes", "無更新說明");
                int localCode = getLocalVersionCode();

                if (!StudyCloudClient.isValidHttpsEndpoint(apkUrl)) {
                    Toast.makeText(this, "⚠️ version.json 內未設定有效的 HTTPS apkUrl", Toast.LENGTH_LONG).show();
                    return;
                }

                boolean hasNew = remoteCode > localCode;
                String msg = (hasNew
                        ? "發現新版本：v" + remoteName + " (build " + remoteCode + ")\n目前版本：" + getLocalVersionLabel()
                        : "✅ 目前已是最新版本（" + getLocalVersionLabel() + "）")
                        + "\n\n【更新內容】\n" + notes;

                AlertDialog.Builder builder = new AlertDialog.Builder(this)
                        .setTitle(hasNew ? "📲 發現 App 新版本" : "📲 版本檢查結果")
                        .setMessage(msg)
                        .setNegativeButton("取消", null);
                builder.setPositiveButton(hasNew ? "立即下載並靜默升級" : "強制重新安裝",
                        (d, w) -> downloadAndSilentInstallApk(apkUrl));
                builder.show();
            });
        });
    }

    private void downloadAndSilentInstallApk(String apkUrl) {
        Toast.makeText(this, "⏳ 正在背景下載新版 APK，請勿關閉平板...", Toast.LENGTH_LONG).show();
        executor.execute(() -> {
            File apkFile = new File(getCacheDir(), "update.apk");
            StudyCloudClient.Result dl = StudyCloudClient.downloadFile(apkUrl, apkFile);
            if (!dl.ok) {
                runOnUiThread(() -> Toast.makeText(this, "❌ " + dl.message, Toast.LENGTH_LONG).show());
                return;
            }
            try {
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int sessionId = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(sessionId)) {
                    try (FileInputStream in = new FileInputStream(apkFile);
                         OutputStream out = session.openWrite("study_update", 0, apkFile.length())) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            out.write(buf, 0, n);
                        }
                        session.fsync(out);
                    }
                    Intent intent = new Intent(this, MainActivity.class);
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= 31) {
                        flags |= PendingIntent.FLAG_IMMUTABLE;
                    }
                    PendingIntent piSender = PendingIntent.getActivity(this, 901, intent, flags);
                    runOnUiThread(() -> Toast.makeText(this, "✅ 下載完成，正在靜默安裝更新並重啟...", Toast.LENGTH_LONG).show());
                    session.commit(piSender.getIntentSender());
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "❌ 安裝失敗：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void updateHonorBadge() {
        if (btnHonorBadge == null || dbHelper == null) return;
        StudyDatabaseHelper.GamifyStatus st = dbHelper.getGamifyStatus();
        btnHonorBadge.setText("🏆 LV." + st.level + "｜" + st.spendableXp + "分｜🔥" + st.streakDays);
    }

    private void grantXp(int amount, boolean countsTowardDaily, String label) {
        if (dbHelper == null) return;
        StudyDatabaseHelper.AwardResult res = dbHelper.awardXp(amount, countsTowardDaily);
        updateHonorBadge();
        if (res.dailyBonusTriggered) {
            Toast.makeText(this, "🔥 今日微任務達標！額外獲得 +30 XP 與 1 張凍結卡！", Toast.LENGTH_LONG).show();
        } else if (label != null && !res.leveledUp) {
            Toast.makeText(this, "✨ " + label + " +" + res.gainedXp + " XP", Toast.LENGTH_SHORT).show();
        }
        if (res.leveledUp && !isFinishing()) {
            String cardText = res.drawnCard != null
                    ? "\n\n🎴 獲得學科典藏卡：[" + res.drawnCard.rarity + "] " + res.drawnCard.title
                    + "\n（" + res.drawnCard.subject + "）" + res.drawnCard.flavorText
                    : "";
            new AlertDialog.Builder(this)
                    .setTitle("🎉 升級恭喜！達成 LV." + res.newLevel)
                    .setMessage("你已累積足夠經驗值，繼續保持學習節奏！" + cardText)
                    .setPositiveButton("太棒了", null)
                    .show();
        }
    }

    private void showGamifyHubDialog() {
        StudyDatabaseHelper.GamifyStatus st = dbHelper.getGamifyStatus();
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView tvSummary = new TextView(this);
        tvSummary.setText("🎖️ 目前段位：LV." + st.level + " " + st.rankTitle
                + "\n⭐ 總經驗值：" + st.xp + " XP（升級進度 " + st.xpInLevel + " / " + st.xpForNextLevel + "）"
                + "\n💰 可用兌換積分：" + st.spendableXp + " 分"
                + "\n🔥 連續學習：" + st.streakDays + " 天（🧊 凍結卡：" + st.freezeCards + " 張）"
                + "\n📋 今日微任務：" + Math.min(5, st.dailyTasksDone) + " / 5（滿 5 次送 +30 XP 與凍結卡）"
                + "\n🎴 已收集典藏卡：" + st.cardsCount + " / 20 張");
        tvSummary.setTextSize(13);
        tvSummary.setLineSpacing(dp(3), 1.15f);
        tvSummary.setTextColor(Color.parseColor("#1E293B"));
        tvSummary.setBackgroundDrawable(makeRoundBg("#FEF3C7", 8));
        tvSummary.setPadding(dp(12), dp(10), dp(12), dp(10));
        box.addView(tvSummary);

        LinearLayout cardBtnRow = new LinearLayout(this);
        cardBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        cardBtnRow.setPadding(0, dp(10), 0, dp(10));
        Button btnDraw = makeActionBtn("🎴 抽學科卡 (-80分)", "#D97706");
        Button btnAlbum = makeActionBtn("📚 我的卡冊 (" + st.cardsCount + "/20)", "#0369A1");
        ((LinearLayout.LayoutParams) btnAlbum.getLayoutParams()).setMargins(dp(8), 0, 0, 0);
        cardBtnRow.addView(btnDraw);
        cardBtnRow.addView(btnAlbum);
        box.addView(cardBtnRow);

        TextView tvShopHeader = new TextView(this);
        tvShopHeader.setText("🎁 獎勵兌換商店（需家長核銷）");
        tvShopHeader.setTextSize(14);
        tvShopHeader.setTypeface(null, Typeface.BOLD);
        tvShopHeader.setTextColor(Color.parseColor("#0F766E"));
        tvShopHeader.setPadding(0, dp(4), 0, dp(6));
        box.addView(tvShopHeader);

        List<StudyDatabaseHelper.RewardItem> rewards = dbHelper.getRewardItems();
        for (final StudyDatabaseHelper.RewardItem r : rewards) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundDrawable(makeRoundBg("#F8FAFC", 6));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.setMargins(0, 0, 0, dp(6));

            TextView tvR = new TextView(this);
            tvR.setText(r.title + "\n需 " + r.costXp + " 分（已換 " + r.redeemedCount + " 次）");
            tvR.setTextSize(12);
            tvR.setTextColor(Color.parseColor("#1E293B"));
            row.addView(tvR, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button btnRedeem = makeActionBtn("兌換", st.spendableXp >= r.costXp ? "#16A34A" : "#94A3B8");
            btnRedeem.setTextSize(12);
            btnRedeem.setOnClickListener(v -> {
                if (dbHelper.redeemReward(r.id)) {
                    updateHonorBadge();
                    Toast.makeText(this, "✅ 已申請兌換「" + r.title + "」，請找家長核銷！", Toast.LENGTH_LONG).show();
                    showGamifyHubDialog();
                } else {
                    Toast.makeText(this, "積分不足（需 " + r.costXp + " 分）", Toast.LENGTH_SHORT).show();
                }
            });
            row.addView(btnRedeem);
            box.addView(row, rLp);
        }

        List<StudyDatabaseHelper.VoucherItem> vouchers = dbHelper.getVouchers();
        if (!vouchers.isEmpty()) {
            TextView tvVHeader = new TextView(this);
            tvVHeader.setText("🎫 兌換券紀錄");
            tvVHeader.setTextSize(14);
            tvVHeader.setTypeface(null, Typeface.BOLD);
            tvVHeader.setTextColor(Color.parseColor("#334155"));
            tvVHeader.setPadding(0, dp(8), 0, dp(6));
            box.addView(tvVHeader);

            for (final StudyDatabaseHelper.VoucherItem vItem : vouchers) {
                LinearLayout vRow = new LinearLayout(this);
                vRow.setOrientation(LinearLayout.HORIZONTAL);
                vRow.setGravity(Gravity.CENTER_VERTICAL);
                vRow.setBackgroundDrawable(makeRoundBg("pending".equals(vItem.status) ? "#FEF2F2" : "#F0FDF4", 6));
                vRow.setPadding(dp(10), dp(6), dp(10), dp(6));
                LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                vLp.setMargins(0, 0, 0, dp(4));

                TextView tvV = new TextView(this);
                tvV.setText(("pending".equals(vItem.status) ? "⏳ 待核銷：" : "✅ 已核銷：") + vItem.rewardTitle);
                tvV.setTextSize(12);
                tvV.setTextColor(Color.parseColor("#1E293B"));
                vRow.addView(tvV, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                if ("pending".equals(vItem.status)) {
                    Button btnVerify = makeActionBtn("🔑 家長核銷", "#DC2626");
                    btnVerify.setTextSize(11);
                    btnVerify.setOnClickListener(btn -> verifyVoucherWithPin(vItem.id));
                    vRow.addView(btnVerify);
                }
                box.addView(vRow, vLp);
            }
        }

        scroll.addView(box);
        final AlertDialog hubDialog = new AlertDialog.Builder(this)
                .setTitle("🏆 學習榮耀殿堂與獎勵商店")
                .setView(scroll)
                .setNegativeButton("關閉", null)
                .create();

        btnDraw.setOnClickListener(v -> {
            StudyDatabaseHelper.CardItem card = dbHelper.drawCardWithPoints(80);
            if (card == null) {
                Toast.makeText(this, "可用積分不足 80 分！多讀課文或練習題目即可累積。", Toast.LENGTH_SHORT).show();
                return;
            }
            updateHonorBadge();
            hubDialog.dismiss();
            new AlertDialog.Builder(this)
                    .setTitle("🎴 抽中典藏卡！[" + card.rarity + "]")
                    .setMessage("【" + card.subject + "】" + card.title + "\n\n" + card.flavorText)
                    .setPositiveButton("收進卡冊", (d, w) -> showGamifyHubDialog())
                    .show();
        });

        btnAlbum.setOnClickListener(v -> showCardAlbumDialog());
        hubDialog.show();
    }

    private void showCardAlbumDialog() {
        List<StudyDatabaseHelper.CardItem> cards = dbHelper.getAllCardsWithOwnership();
        StringBuilder sb = new StringBuilder();
        for (StudyDatabaseHelper.CardItem c : cards) {
            sb.append(c.owned ? "✅ [" : "🔒 [").append(c.rarity).append("] ")
                    .append(c.subject).append("・").append(c.title).append("\n")
                    .append(c.owned ? "   " + c.flavorText : "   （升級或抽卡即可解鎖）")
                    .append("\n\n");
        }
        new AlertDialog.Builder(this)
                .setTitle("📚 高中全科典藏卡冊")
                .setMessage(sb.toString().trim())
                .setPositiveButton("返回", null)
                .show();
    }

    private void verifyVoucherWithPin(long voucherId) {
        if (!prefs.contains(KEY_PIN_HASH) || !prefs.contains(KEY_PIN_SALT)) {
            dbHelper.verifyVoucher(voucherId);
            Toast.makeText(this, "✅ 已核銷獎勵（建議先於管理員設定 PIN 碼）", Toast.LENGTH_SHORT).show();
            showGamifyHubDialog();
            return;
        }
        final EditText etPin = new EditText(this);
        etPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etPin.setHint("請家長輸入管理員 PIN 碼核銷");
        new AlertDialog.Builder(this)
                .setTitle("🔑 家長核銷獎勵")
                .setView(etPin)
                .setPositiveButton("確認核銷", (d, w) -> {
                    if (verifyAdminPin(etPin.getText().toString().trim())) {
                        dbHelper.verifyVoucher(voucherId);
                        Toast.makeText(this, "✅ 獎勵已核銷完成！", Toast.LENGTH_SHORT).show();
                        showGamifyHubDialog();
                    } else {
                        Toast.makeText(this, "❌ PIN 碼錯誤", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openManageRewardsDialog() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(8));

        final EditText etTitle = new EditText(this);
        etTitle.setHint("新增獎勵名稱（例：週末玩 Switch 30分鐘）");
        box.addView(etTitle);

        final EditText etCost = new EditText(this);
        etCost.setInputType(InputType.TYPE_CLASS_NUMBER);
        etCost.setHint("所需積分（例：300）");
        box.addView(etCost);

        Button btnAdd = makeActionBtn("➕ 新增獎勵項目", "#16A34A");
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        aLp.setMargins(0, dp(6), 0, dp(10));
        box.addView(btnAdd, aLp);

        List<StudyDatabaseHelper.RewardItem> items = dbHelper.getRewardItems();
        for (final StudyDatabaseHelper.RewardItem item : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView tv = new TextView(this);
            tv.setText(item.title + "（" + item.costXp + " 分）");
            tv.setTextSize(13);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button btnDel = makeActionBtn("刪除", "#DC2626");
            btnDel.setTextSize(11);
            btnDel.setOnClickListener(v -> {
                dbHelper.deleteRewardItem(item.id);
                openManageRewardsDialog();
            });
            row.addView(btnDel);
            box.addView(row);
        }
        scroll.addView(box);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("🎁 管理獎勵商店項目")
                .setView(scroll)
                .setNegativeButton("關閉", null)
                .create();

        btnAdd.setOnClickListener(v -> {
            String t = etTitle.getText().toString().trim();
            String cStr = etCost.getText().toString().trim();
            if (t.isEmpty() || !cStr.matches("\\d+")) {
                Toast.makeText(this, "請輸入有效的獎勵名稱與正整數積分", Toast.LENGTH_SHORT).show();
                return;
            }
            int cost = Integer.parseInt(cStr);
            if (cost <= 0) {
                Toast.makeText(this, "積分須大於 0", Toast.LENGTH_SHORT).show();
                return;
            }
            dbHelper.addRewardItem(t, cost);
            dlg.dismiss();
            openManageRewardsDialog();
        });
        dlg.show();
    }

    private void openAdminPinGate() {
        boolean hasPin = prefs.contains(KEY_PIN_HASH) && prefs.contains(KEY_PIN_SALT);
        final EditText etPin = new EditText(this);
        etPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etPin.setHint(hasPin ? "請輸入管理員 PIN 碼" : "首次使用：請設定 4~8 位數管理員 PIN 碼");

        new AlertDialog.Builder(this)
                .setTitle(hasPin ? "🔐 管理員驗證" : "🔑 設定管理員 PIN 碼")
                .setView(etPin)
                .setPositiveButton("確定", (d, w) -> {
                    String pin = etPin.getText().toString().trim();
                    if (!pin.matches("\\d{4,8}")) {
                        Toast.makeText(this, "PIN 碼須為 4 到 8 位數字", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!hasPin) {
                        saveAdminPin(pin);
                        Toast.makeText(this, "管理員 PIN 碼已設定", Toast.LENGTH_SHORT).show();
                        openAdminSettingsDialog();
                    } else if (verifyAdminPin(pin)) {
                        openAdminSettingsDialog();
                    } else {
                        Toast.makeText(this, "❌ PIN 碼錯誤", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openAdminSettingsDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(16), dp(12), dp(16), dp(8));

        TextView tvInfo = new TextView(this);
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
        boolean isOwner = dpm != null && dpm.isDeviceOwnerApp(getPackageName());
        tvInfo.setText("Device Owner 狀態：" + (isOwner ? "✅ 已啟用（完整鎖機）" : "⚠️ 未啟用（僅支援一般螢幕釘選）"));
        tvInfo.setTextSize(13);
        tvInfo.setPadding(0, 0, 0, dp(10));
        layout.addView(tvInfo);

        TextView tvSyncLabel = new TextView(this);
        tvSyncLabel.setText("遠端教材／題庫下載網址（GitHub Raw JSON 或 Apps Script）：");
        tvSyncLabel.setTextSize(13);
        layout.addView(tvSyncLabel);

        final EditText etCurriculumUrl = new EditText(this);
        String savedSyncUrl = prefs.getString(KEY_CURRICULUM_URL, "").trim();
        etCurriculumUrl.setText(savedSyncUrl.isEmpty() ? DEFAULT_CURRICULUM_URL : savedSyncUrl);
        etCurriculumUrl.setHint(DEFAULT_CURRICULUM_URL);
        etCurriculumUrl.setTextSize(12);
        layout.addView(etCurriculumUrl);

        TextView tvVerLabel = new TextView(this);
        tvVerLabel.setText("App 版本檢查網址（GitHub version.json）：");
        tvVerLabel.setTextSize(13);
        tvVerLabel.setPadding(0, dp(6), 0, 0);
        layout.addView(tvVerLabel);

        final EditText etVersionUrl = new EditText(this);
        String savedVerUrl = prefs.getString(KEY_VERSION_URL, "").trim();
        etVersionUrl.setText(savedVerUrl.isEmpty() ? DEFAULT_VERSION_URL : savedVerUrl);
        etVersionUrl.setHint(DEFAULT_VERSION_URL);
        etVersionUrl.setTextSize(12);
        layout.addView(etVersionUrl);

        TextView tvUrlLabel = new TextView(this);
        tvUrlLabel.setText("AI 課業助教代理端點（Apps Script，選填）：");
        tvUrlLabel.setTextSize(13);
        tvUrlLabel.setPadding(0, dp(6), 0, 0);
        layout.addView(tvUrlLabel);

        final EditText etUrl = new EditText(this);
        etUrl.setText(prefs.getString(KEY_ENDPOINT_URL, ""));
        etUrl.setHint("https://script.google.com/macros/s/.../exec");
        etUrl.setTextSize(12);
        layout.addView(etUrl);

        boolean kioskOn = prefs.getBoolean(KEY_KIOSK_ENABLED, false);
        int breakMins = prefs.getInt(KEY_BREAK_MINS, 30);

        Button btnUpdateApk = makeActionBtn("📲 檢查並一鍵更新 App（目前 " + getLocalVersionLabel() + "）", "#2563EB");
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        uLp.setMargins(0, dp(10), 0, dp(6));
        btnUpdateApk.setOnClickListener(v -> checkAndPromptAppUpdate(etVersionUrl.getText().toString().trim()));
        layout.addView(btnUpdateApk, uLp);

        Button btnProgress = makeActionBtn("📊 查看學生學習進度報告（免連網）", "#0F766E");
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        pLp.setMargins(0, 0, 0, dp(6));
        btnProgress.setOnClickListener(v -> showProgressReportDialog());
        layout.addView(btnProgress, pLp);

        Button btnManageRewards = makeActionBtn("🎁 管理獎勵商店項目（自訂積分禮物）", "#7C3AED");
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        rLp.setMargins(0, 0, 0, dp(6));
        btnManageRewards.setOnClickListener(v -> openManageRewardsDialog());
        layout.addView(btnManageRewards, rLp);

        Button btnResetXp = makeActionBtn("🔄 積分清零／重設闖關進度", "#DC2626");
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        xLp.setMargins(0, 0, 0, dp(6));
        btnResetXp.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("積分清零確認")
                .setMessage("請選擇要重設的範圍：\n• 「僅清零積分與卡片」：將 XP、可用積分、連勝天數、收集卡片與兌換券歸零（保留課程通關✅）。\n• 「全部重設」：連同課程通關狀態與學習紀錄一併清零。")
                .setPositiveButton("僅清零積分與卡片", (d, w) -> {
                    dbHelper.resetGamificationAndProgress(false);
                    updateHonorBadge();
                    refreshLeftPanel();
                    Toast.makeText(this, "已將積分、連勝與卡片清零", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("全部重設", (d, w) -> {
                    dbHelper.resetGamificationAndProgress(true);
                    updateHonorBadge();
                    refreshLeftPanel();
                    Toast.makeText(this, "已將積分與所有闖關進度重設歸零", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show());
        layout.addView(btnResetXp, xLp);

        Button btnBreakSetting = makeTabBtn("🌿 休息提醒間隔：目前 " + (breakMins == 0 ? "關閉" : breakMins + " 分鐘") + "（點擊切換）", false);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        bLp.setMargins(0, 0, 0, dp(4));
        btnBreakSetting.setOnClickListener(v -> {
            int cur = prefs.getInt(KEY_BREAK_MINS, 30);
            int next = (cur == 30) ? 45 : (cur == 45 ? 20 : (cur == 20 ? 0 : 30));
            prefs.edit().putInt(KEY_BREAK_MINS, next).apply();
            btnBreakSetting.setText("🌿 休息提醒間隔：目前 " + (next == 0 ? "關閉" : next + " 分鐘") + "（點擊切換）");
        });
        layout.addView(btnBreakSetting, bLp);

        ScrollView adminScroll = new ScrollView(this);
        adminScroll.addView(layout);

        new AlertDialog.Builder(this)
                .setTitle("⚙️ 家長 / 管理員設定")
                .setView(adminScroll)
                .setPositiveButton("儲存設定", (d, w) -> {
                    String syncUrl = etCurriculumUrl.getText().toString().trim();
                    String verUrl = etVersionUrl.getText().toString().trim();
                    String url = etUrl.getText().toString().trim();
                    if (!syncUrl.isEmpty() && !StudyCloudClient.isValidHttpsEndpoint(syncUrl)) {
                        Toast.makeText(this, "❌ 教材網址僅允許 https:// 開頭", Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (!verUrl.isEmpty() && !StudyCloudClient.isValidHttpsEndpoint(verUrl)) {
                        Toast.makeText(this, "❌ 版本檢查網址僅允許 https:// 開頭", Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (!url.isEmpty() && !StudyCloudClient.isValidHttpsEndpoint(url)) {
                        Toast.makeText(this, "❌ AI 端點僅允許 https:// 開頭", Toast.LENGTH_LONG).show();
                        return;
                    }
                    prefs.edit()
                            .putString(KEY_CURRICULUM_URL, syncUrl)
                            .putString(KEY_VERSION_URL, verUrl)
                            .putString(KEY_ENDPOINT_URL, url)
                            .apply();
                    Toast.makeText(this, "✅ 設定已儲存", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton(kioskOn ? "🔓 解除 Kiosk 鎖機" : "🔒 啟用 Kiosk 鎖機", (d, w) -> {
                    boolean nextState = !kioskOn;
                    prefs.edit().putBoolean(KEY_KIOSK_ENABLED, nextState).apply();
                    if (nextState) {
                        applyKioskPolicyIfEnabled();
                    } else {
                        try {
                            stopLockTask();
                        } catch (Exception ignored) {
                        }
                    }
                    updateKioskBadge();
                    Toast.makeText(this, nextState ? "已啟用 Kiosk 專注鎖機" : "已解除 Kiosk 鎖機", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("關閉", null)
                .show();
    }

    private void showProgressReportDialog() {
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(dbHelper.buildProgressReportText());
        tv.setTextSize(14);
        tv.setLineSpacing(dp(3), 1.15f);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setTextIsSelectable(true);
        sv.addView(tv);

        new AlertDialog.Builder(this)
                .setTitle("📊 學生學習進度報告（本地離線紀錄）")
                .setView(sv)
                .setPositiveButton("關閉", null)
                .setNeutralButton("清除紀錄", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("確認清除")
                        .setMessage("確定要清除所有本地學習進度紀錄嗎？")
                        .setPositiveButton("確定清除", (d2, w2) -> {
                            dbHelper.clearStudyLogs();
                            Toast.makeText(this, "已清除學習紀錄", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("取消", null)
                        .show())
                .show();
    }

    private void showFocusNudgeDialog() {
        if (isFinishing()) return;
        reminderDialogShowing = true;
        String msg = FOCUS_NUDGES[random.nextInt(FOCUS_NUDGES.length)];
        new AlertDialog.Builder(this)
                .setTitle("✨ 專注學習小提醒")
                .setMessage(msg)
                .setCancelable(false)
                .setPositiveButton("收到，繼續專注！", (d, w) -> reminderDialogShowing = false)
                .show();
    }

    private void showBreakReminderDialog(int mins) {
        if (isFinishing()) return;
        reminderDialogShowing = true;
        secondsSinceBreak = 0;
        new AlertDialog.Builder(this)
                .setTitle("🌿 該起來走走休息囉！")
                .setMessage("你已經專注學習滿 " + mins + " 分鐘了！\n\n"
                        + "建議站起來喝口水、看看遠方讓眼睛放鬆，或到戶外走走伸展運動 5 分鐘，充飽電再回來繼續學習！")
                .setCancelable(false)
                .setPositiveButton("我休息好了，繼續學習", (d, w) -> reminderDialogShowing = false)
                .show();
    }

    private void applyKioskPolicyIfEnabled() {
        if (!prefs.getBoolean(KEY_KIOSK_ENABLED, false)) return;
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = StudyDeviceAdminReceiver.getComponentName(this);
            if (dpm != null && dpm.isDeviceOwnerApp(getPackageName())) {
                dpm.setLockTaskPackages(admin, new String[]{getPackageName()});
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE);
                }
            }
            if (!isInLockTaskMode()) {
                startLockTask();
            }
        } catch (Exception e) {
            // 若非 Device Owner，startLockTask 會觸發系統螢幕釘選確認
        }
    }

    private boolean isInLockTaskMode() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return am.getLockTaskModeState() != ActivityManager.LOCK_TASK_MODE_NONE;
        }
        return false;
    }

    private void saveAdminPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String saltHex = toHex(salt);
        String hash = sha256Hex(saltHex + ":" + pin);
        prefs.edit().putString(KEY_PIN_SALT, saltHex).putString(KEY_PIN_HASH, hash).apply();
    }

    private boolean verifyAdminPin(String pin) {
        String saltHex = prefs.getString(KEY_PIN_SALT, "");
        String expected = prefs.getString(KEY_PIN_HASH, "");
        if (saltHex.isEmpty() || expected.isEmpty()) return false;
        return expected.equals(sha256Hex(saltHex + ":" + pin));
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // ==================== 輔助元件與手寫草稿板 ====================

    private Button makeTabBtn(String text, boolean active) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setBackgroundDrawable(makeRoundBg(active ? "#1D4ED8" : "#E2E8F0", 6));
        b.setTextColor(active ? Color.WHITE : Color.parseColor("#334155"));
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        return b;
    }

    private Button makeActionBtn(String text, String colorHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundDrawable(makeRoundBg(colorHex, 6));
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
        return b;
    }

    private GradientDrawable makeRoundBg(String colorHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(colorHex));
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private GradientDrawable makeCardBg(String fillHex, String strokeHex) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setStroke(dp(1), Color.parseColor(strokeHex));
        gd.setCornerRadius(dp(8));
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /**
     * 輕量級手寫算式草稿紙（供數學計算推導使用）。
     */
    private static class ScratchpadView extends View {
        private final Paint paint = new Paint();
        private final Path path = new Path();
        private Bitmap cacheBitmap;
        private Canvas cacheCanvas;

        public ScratchpadView(Context context) {
            super(context);
            paint.setAntiAlias(true);
            paint.setColor(Color.parseColor("#1E293B"));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(4f);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                cacheBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                cacheCanvas = new Canvas(cacheBitmap);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (cacheBitmap != null) canvas.drawBitmap(cacheBitmap, 0, 0, null);
            canvas.drawPath(path, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float x = event.getX();
            float y = event.getY();
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    path.moveTo(x, y);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    path.lineTo(x, y);
                    break;
                case MotionEvent.ACTION_UP:
                    if (cacheCanvas != null) cacheCanvas.drawPath(path, paint);
                    path.reset();
                    break;
                default:
                    return false;
            }
            invalidate();
            return true;
        }

        public void clear() {
            path.reset();
            if (cacheBitmap != null) cacheBitmap.eraseColor(Color.TRANSPARENT);
            invalidate();
        }
    }

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                int res = tts.setLanguage(Locale.US);
                ttsReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED);
            }
        });
    }

    private void speakEnglish(String text) {
        if (text == null || text.trim().isEmpty()) {
            Toast.makeText(this, "目前沒有可朗讀的英文內容", Toast.LENGTH_SHORT).show();
            return;
        }
        if (tts == null || !ttsReady) {
            if (tts != null) {
                int res = tts.setLanguage(Locale.US);
                ttsReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED);
            }
            if (!ttsReady) {
                Toast.makeText(this, "英文語音引擎尚未就緒，請確認平板已安裝 Google 英文離線語音包", Toast.LENGTH_LONG).show();
                return;
            }
        }
        tts.setSpeechRate(ttsSpeechRate);
        tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, null, "study_tts_" + System.currentTimeMillis());
    }

    private void stopSpeaking() {
        if (tts != null) {
            tts.stop();
        }
    }

    private String extractEnglishForTts(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "";
        if (raw.contains("7000 單字隨堂測驗")) {
            int s = raw.indexOf('「');
            int e = raw.indexOf('」');
            if (s >= 0 && e > s + 1) {
                return raw.substring(s + 1, e).trim();
            }
        }
        StringBuilder sb = new StringBuilder();
        boolean hasLetter = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                hasLetter = true;
                sb.append(c);
            } else if ((c >= '0' && c <= '9') || " ',-.:;?!()/\n".indexOf(c) >= 0) {
                sb.append(c == '\n' ? ' ' : c);
            } else {
                sb.append(' ');
            }
        }
        if (!hasLetter) return "";
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /**
     * 寬鬆比對學生輸入的數學答案與標準答案（支援全半形、空白、單位略去、分數與小數近似及多子題核心值）。
     */
    private boolean isMathAnswerMatch(String userRaw, String expectedRaw) {
        if (userRaw == null || expectedRaw == null) return false;
        String u = normalizeMathStr(userRaw);
        String e = normalizeMathStr(expectedRaw);
        if (u.isEmpty() || e.isEmpty()) return false;
        if (u.equals(e)) return true;

        // 去除常見變數前綴 (x=, y=, f'(2)=, p(a|b)= 等) 再比對
        String uCore = u.replaceAll("^[a-z'()|]+=", "");
        String eCore = e.replaceAll("^[a-z'()|]+=", "");
        if (!uCore.isEmpty() && uCore.equals(eCore)) return true;

        // 支援單一數值（含整數、小數或分數 a/b）近似比對
        Double uVal = tryParseMathNumber(uCore);
        Double eVal = tryParseMathNumber(eCore);
        if (uVal != null && eVal != null && Math.abs(uVal - eVal) < 1e-4) return true;

        // 若標準答案包含多個部分（以逗號或分號分隔），允許學生輸入完整或全數值匹配
        String[] eParts = e.split("[,;]+");
        if (eParts.length > 1) {
            String[] uParts = u.split("[,;\\s]+");
            if (uParts.length == eParts.length) {
                boolean allOk = true;
                for (int i = 0; i < eParts.length; i++) {
                    if (!isMathAnswerMatch(uParts[i], eParts[i])) {
                        allOk = false;
                        break;
                    }
                }
                if (allOk) return true;
            }
        }
        return false;
    }

    private String normalizeMathStr(String s) {
        String out = s.trim().toLowerCase(Locale.ROOT)
                .replace("＝", "=").replace("，", ",").replace("；", ";")
                .replace("（", "(").replace("）", ")").replace("－", "-").replace("＋", "+")
                .replace("：", ":").replace("＜", "<").replace("＞", ">")
                .replace("sqrt(", "√").replace(" ", "");
        // 移除常見中文單位與說明字詞
        out = out.replaceAll("(餘式|最小值|最大值|極大值|極小值|頂點|圓心|半徑|小時|公里|公尺|種|元|個|度|cm|m)", "");
        return out;
    }

    private Double tryParseMathNumber(String s) {
        try {
            if (s.contains("/")) {
                String[] p = s.split("/");
                if (p.length == 2) {
                    double den = Double.parseDouble(p[1]);
                    if (Math.abs(den) > 1e-9) return Double.parseDouble(p[0]) / den;
                }
            }
            return Double.parseDouble(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void renderScienceDiagramIfApplicable(LinearLayout contentBox, StudyDatabaseHelper.Lesson lesson) {
        String key = detectDiagramType(lesson.subject, lesson.title, lesson.unit);
        if (key == null) return;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundDrawable(makeCardBg("#F8FAFC", "#CBD5E1"));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.setMargins(0, dp(12), 0, dp(4));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("🖼️ 原理圖解說明（對照上方公式與例題理解）");
        tvTitle.setTextSize(13);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(Color.parseColor("#0F766E"));
        tvTitle.setPadding(0, 0, 0, dp(6));
        card.addView(tvTitle);

        ScienceDiagramView dv = new ScienceDiagramView(this, key);
        card.addView(dv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(210)));
        contentBox.addView(card, cLp);
    }

    private String detectDiagramType(String subject, String title, String unit) {
        String s = ((title == null ? "" : title) + " " + (unit == null ? "" : unit));
        if ("物理".equals(subject)) {
            if (s.contains("等加速") || s.contains("運動學")) return "phy_vt";
            if (s.contains("拋體")) return "phy_projectile";
            if (s.contains("牛頓") || s.contains("摩擦") || s.contains("靜力") || s.contains("力學") || s.contains("力矩")) return "phy_incline";
            if (s.contains("電路") || s.contains("歐姆") || s.contains("電流") || s.contains("克希荷夫") || s.contains("基爾霍夫") || s.contains("電容器")) return "phy_circuit";
            if (s.contains("光") || s.contains("波") || s.contains("折射") || s.contains("透鏡") || s.contains("干涉")) return "phy_optics";
            return "phy_incline";
        }
        if ("化學".equals(subject)) {
            if (s.contains("原子") || s.contains("週期表")) return "chem_atom";
            if (s.contains("鍵") || s.contains("極性") || s.contains("分子形狀")) return "chem_bond";
            if (s.contains("活化能") || s.contains("反應熱") || s.contains("反應速率") || s.contains("焓") || s.contains("催化")) return "chem_energy";
            if (s.contains("滴定") || s.contains("酸鹼") || s.contains("pH") || s.contains("緩衝")) return "chem_titration";
            if (s.contains("電池") || s.contains("電化學") || s.contains("氧化還原")) return "chem_battery";
            return "chem_energy";
        }
        if ("地科".equals(subject)) {
            if (s.contains("月相") || s.contains("日月食") || s.contains("太陽系") || s.contains("天球") || s.contains("適居帶")) return "earth_moon";
            if (s.contains("鋒面") || s.contains("颱風") || s.contains("季風") || s.contains("雲霧") || s.contains("大氣") || s.contains("地轉風")) return "earth_front";
            if (s.contains("岩石") || s.contains("礦物") || s.contains("沉積岩") || s.contains("地質年代")) return "earth_rock";
            return "earth_plate";
        }
        if ("地理".equals(subject)) {
            if (s.contains("地圖") || s.contains("GIS") || s.contains("等高線")) return "geo_contour";
            if (s.contains("氣溫雨量") || s.contains("氣候")) return "geo_climate";
            if (s.contains("風") || s.contains("大氣環流")) return "geo_wind";
            return "geo_river";
        }
        if ("歷史".equals(subject)) {
            if (s.contains("冷戰") || s.contains("大戰") || s.contains("全球化") || s.contains("工業革命") || s.contains("文藝復興") || s.contains("去殖民")) return "hist_coldwar";
            if (s.contains("秦漢") || s.contains("唐宋") || s.contains("近代中國") || s.contains("明治") || s.contains("蒙古") || s.contains("明清") || s.contains("東亞")) return "hist_east_asia";
            return "hist_tw_timeline";
        }
        if ("公民".equals(subject)) {
            if (s.contains("供需") || s.contains("經濟") || s.contains("市場失靈") || s.contains("所得") || s.contains("貿易") || s.contains("貨幣") || s.contains("稅")) return "civ_supply_demand";
            if (s.contains("民法") || s.contains("刑法") || s.contains("行政法") || s.contains("憲法法庭") || s.contains("消保") || s.contains("契約")) return "civ_law_flow";
            return "civ_gov_check";
        }
        return null;
    }

    /**
     * 原生向量科學圖解畫布：100% 離線清晰繪製物理與化學核心原理圖。
     */
    private static class ScienceDiagramView extends View {
        private final String type;
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ScienceDiagramView(Context ctx, String type) {
            super(ctx);
            this.type = type;
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(4f);
            fillPaint.setStyle(Paint.Style.FILL);
            textPaint.setTextSize(26f);
            textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            dashPaint.setStyle(Paint.Style.STROKE);
            dashPaint.setStrokeWidth(3f);
            dashPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{10f, 8f}, 0));
        }

        private void drawArrow(Canvas c, float x1, float y1, float x2, float y2, int color) {
            linePaint.setColor(color);
            c.drawLine(x1, y1, x2, y2, linePaint);
            double ang = Math.atan2(y2 - y1, x2 - x1);
            float len = 14f;
            c.drawLine(x2, y2, (float) (x2 - len * Math.cos(ang - 0.5)), (float) (y2 - len * Math.sin(ang - 0.5)), linePaint);
            c.drawLine(x2, y2, (float) (x2 - len * Math.cos(ang + 0.5)), (float) (y2 - len * Math.sin(ang + 0.5)), linePaint);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            c.drawColor(Color.WHITE);

            if ("phy_vt".equals(type)) {
                drawPhyVt(c, w, h);
            } else if ("phy_incline".equals(type)) {
                drawPhyIncline(c, w, h);
            } else if ("phy_projectile".equals(type)) {
                drawPhyProjectile(c, w, h);
            } else if ("phy_circuit".equals(type)) {
                drawPhyCircuit(c, w, h);
            } else if ("phy_optics".equals(type)) {
                drawPhyOptics(c, w, h);
            } else if ("chem_atom".equals(type)) {
                drawChemAtom(c, w, h);
            } else if ("chem_bond".equals(type)) {
                drawChemBond(c, w, h);
            } else if ("chem_energy".equals(type)) {
                drawChemEnergy(c, w, h);
            } else if ("chem_titration".equals(type)) {
                drawChemTitration(c, w, h);
            } else if ("chem_battery".equals(type)) {
                drawChemBattery(c, w, h);
            } else if ("earth_plate".equals(type)) {
                drawEarthPlate(c, w, h);
            } else if ("earth_front".equals(type)) {
                drawEarthFront(c, w, h);
            } else if ("earth_moon".equals(type)) {
                drawEarthMoon(c, w, h);
            } else if ("earth_rock".equals(type)) {
                drawEarthRock(c, w, h);
            } else if ("geo_contour".equals(type)) {
                drawGeoContour(c, w, h);
            } else if ("geo_wind".equals(type)) {
                drawGeoWind(c, w, h);
            } else if ("geo_climate".equals(type)) {
                drawGeoClimate(c, w, h);
            } else if ("geo_river".equals(type)) {
                drawGeoRiver(c, w, h);
            } else if ("hist_tw_timeline".equals(type)) {
                drawHistTwTimeline(c, w, h);
            } else if ("hist_east_asia".equals(type)) {
                drawHistEastAsia(c, w, h);
            } else if ("hist_coldwar".equals(type)) {
                drawHistColdWar(c, w, h);
            } else if ("civ_supply_demand".equals(type)) {
                drawCivSupplyDemand(c, w, h);
            } else if ("civ_gov_check".equals(type)) {
                drawCivGovCheck(c, w, h);
            } else if ("civ_law_flow".equals(type)) {
                drawCivLawFlow(c, w, h);
            }
        }

        private void drawPhyVt(Canvas c, float w, float h) {
            float ox = w * 0.14f, oy = h * 0.82f;
            drawArrow(c, ox, oy, w * 0.88f, oy, Color.parseColor("#334155"));
            drawArrow(c, ox, oy, ox, h * 0.12f, Color.parseColor("#334155"));
            textPaint.setColor(Color.parseColor("#0F172A"));
            c.drawText("v (m/s)", ox - 20, h * 0.10f, textPaint);
            c.drawText("t (s)", w * 0.84f, oy + 28, textPaint);

            Path area = new Path();
            area.moveTo(ox, oy - h * 0.18f);
            area.lineTo(w * 0.72f, h * 0.22f);
            area.lineTo(w * 0.72f, oy);
            area.lineTo(ox, oy);
            area.close();
            fillPaint.setColor(Color.parseColor("#DBEAFE"));
            c.drawPath(area, fillPaint);

            linePaint.setColor(Color.parseColor("#2563EB"));
            c.drawLine(ox, oy - h * 0.18f, w * 0.72f, h * 0.22f, linePaint);
            dashPaint.setColor(Color.parseColor("#64748B"));
            c.drawLine(w * 0.72f, h * 0.22f, w * 0.72f, oy, dashPaint);

            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("v₀", ox - 38, oy - h * 0.17f, textPaint);
            c.drawText("斜率 = 加速度 a", w * 0.30f, h * 0.30f, textPaint);
            textPaint.setColor(Color.parseColor("#0369A1"));
            c.drawText("藍色梯形面積 = 位移 Δx = ½(v₀+v)t", w * 0.24f, oy - h * 0.12f, textPaint);
        }

        private void drawPhyIncline(Canvas c, float w, float h) {
            float x1 = w * 0.18f, y1 = h * 0.84f;
            float x2 = w * 0.82f, y2 = h * 0.84f;
            float x3 = w * 0.82f, y3 = h * 0.26f;
            linePaint.setColor(Color.parseColor("#475569"));
            c.drawLine(x1, y1, x2, y2, linePaint);
            c.drawLine(x2, y2, x3, y3, linePaint);
            c.drawLine(x1, y1, x3, y3, linePaint);

            float cx = w * 0.52f, cy = h * 0.50f;
            fillPaint.setColor(Color.parseColor("#FDE68A"));
            c.drawCircle(cx, cy, 18f, fillPaint);
            linePaint.setColor(Color.parseColor("#D97706"));
            c.drawCircle(cx, cy, 18f, linePaint);

            drawArrow(c, cx, cy, cx, cy + h * 0.28f, Color.parseColor("#DC2626")); // mg
            drawArrow(c, cx, cy, cx - w * 0.10f, cy - h * 0.22f, Color.parseColor("#16A34A")); // N
            drawArrow(c, cx, cy, cx + w * 0.14f, cy - h * 0.12f, Color.parseColor("#2563EB")); // f
            drawArrow(c, cx, cy, cx - w * 0.14f, cy + h * 0.12f, Color.parseColor("#9333EA")); // mgsin

            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("mg (重力)", cx + 8, cy + h * 0.27f, textPaint);
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("正向力 N", cx - w * 0.15f, cy - h * 0.24f, textPaint);
            textPaint.setColor(Color.parseColor("#2563EB"));
            c.drawText("摩擦力 f", cx + w * 0.15f, cy - h * 0.10f, textPaint);
            textPaint.setColor(Color.parseColor("#9333EA"));
            c.drawText("下滑分力 mg·sinθ", cx - w * 0.34f, cy + h * 0.12f, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("θ", x1 + 42, y1 - 8, textPaint);
        }

        private void drawPhyProjectile(Canvas c, float w, float h) {
            float sx = w * 0.15f, sy = h * 0.25f;
            float gx = w * 0.85f, gy = h * 0.82f;
            linePaint.setColor(Color.parseColor("#475569"));
            c.drawLine(w * 0.05f, sy, sx, sy, linePaint);
            c.drawLine(sx, sy, sx, gy, linePaint);
            c.drawLine(w * 0.05f, gy, gx, gy, linePaint);

            Path arc = new Path();
            arc.moveTo(sx, sy);
            arc.quadTo(w * 0.55f, sy, w * 0.78f, gy);
            dashPaint.setColor(Color.parseColor("#2563EB"));
            c.drawPath(arc, dashPaint);

            drawArrow(c, sx, sy, sx + w * 0.18f, sy, Color.parseColor("#16A34A"));
            drawArrow(c, sx, sy, sx, sy + h * 0.22f, Color.parseColor("#DC2626"));
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("水平等速 vx (不變)", sx + w * 0.06f, sy - 12, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("鉛直自由落體 g", sx + 10, sy + h * 0.22f, textPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("水平射程 R = vx · t", w * 0.42f, gy - 14, textPaint);
        }

        private void drawPhyCircuit(Canvas c, float w, float h) {
            float l = w * 0.18f, r = w * 0.82f, t = h * 0.25f, b = h * 0.75f;
            linePaint.setColor(Color.parseColor("#334155"));
            c.drawRect(l, t, r, b, linePaint);
            // 電池
            fillPaint.setColor(Color.WHITE);
            c.drawRect(l - 12, h * 0.42f, l + 12, h * 0.58f, fillPaint);
            linePaint.setColor(Color.parseColor("#DC2626"));
            c.drawLine(l - 22, h * 0.45f, l + 22, h * 0.45f, linePaint);
            linePaint.setColor(Color.parseColor("#334155"));
            c.drawLine(l - 12, h * 0.55f, l + 12, h * 0.55f, linePaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("電池 V", l - 85, h * 0.52f, textPaint);
            // 電阻 R1, R2
            fillPaint.setColor(Color.parseColor("#DBEAFE"));
            c.drawRect(w * 0.34f, t - 16, w * 0.48f, t + 16, fillPaint);
            c.drawRect(w * 0.60f, t - 16, w * 0.74f, t + 16, fillPaint);
            linePaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawRect(w * 0.34f, t - 16, w * 0.48f, t + 16, linePaint);
            c.drawRect(w * 0.60f, t - 16, w * 0.74f, t + 16, linePaint);
            textPaint.setColor(Color.parseColor("#1E3A8A"));
            c.drawText("R₁", w * 0.39f, t + 8, textPaint);
            c.drawText("R₂", w * 0.65f, t + 8, textPaint);
            drawArrow(c, w * 0.40f, b, w * 0.62f, b, Color.parseColor("#EA580C"));
            textPaint.setColor(Color.parseColor("#EA580C"));
            c.drawText("電流 I = V / (R₁ + R₂)", w * 0.34f, b - 14, textPaint);
        }

        private void drawPhyOptics(Canvas c, float w, float h) {
            float my = h * 0.50f, cx = w * 0.50f;
            fillPaint.setColor(Color.parseColor("#E0F2FE"));
            c.drawRect(w * 0.08f, my, w * 0.92f, h * 0.90f, fillPaint);
            linePaint.setColor(Color.parseColor("#0284C7"));
            c.drawLine(w * 0.08f, my, w * 0.92f, my, linePaint);
            dashPaint.setColor(Color.parseColor("#64748B"));
            c.drawLine(cx, h * 0.12f, cx, h * 0.88f, dashPaint);
            drawArrow(c, w * 0.24f, h * 0.16f, cx, my, Color.parseColor("#DC2626"));
            drawArrow(c, cx, my, w * 0.66f, h * 0.84f, Color.parseColor("#16A34A"));
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("入射光 (θ₁)", w * 0.18f, h * 0.30f, textPaint);
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("折射光 (θ₂) n₁sinθ₁ = n₂sinθ₂", w * 0.55f, h * 0.72f, textPaint);
            textPaint.setColor(Color.parseColor("#475569"));
            c.drawText("法線", cx + 8, h * 0.18f, textPaint);
        }

        private void drawChemAtom(Canvas c, float w, float h) {
            float cx = w * 0.38f, cy = h * 0.50f;
            linePaint.setColor(Color.parseColor("#94A3B8"));
            c.drawCircle(cx, cy, 42f, linePaint);
            c.drawCircle(cx, cy, 74f, linePaint);
            fillPaint.setColor(Color.parseColor("#EF4444"));
            c.drawCircle(cx, cy, 16f, fillPaint);
            fillPaint.setColor(Color.parseColor("#2563EB"));
            c.drawCircle(cx - 42f, cy, 7f, fillPaint);
            c.drawCircle(cx + 42f, cy, 7f, fillPaint);
            c.drawCircle(cx, cy - 74f, 7f, fillPaint);
            c.drawCircle(cx, cy + 74f, 7f, fillPaint);
            c.drawCircle(cx - 74f, cy, 7f, fillPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("原子核 (質子p⁺ + 中子n⁰)", w * 0.58f, h * 0.32f, textPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("外層電子 e⁻ (決定化學性質)", w * 0.58f, h * 0.56f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("原子序 = 質子數 = 中性電子數", w * 0.58f, h * 0.78f, textPaint);
        }

        private void drawChemBond(Canvas c, float w, float h) {
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("1. 離子鍵 (電子轉移：金屬→非金屬)", w * 0.08f, h * 0.25f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("Na (失e⁻) ──e⁻──▶ Cl (得e⁻)  ⇒  Na⁺ Cl⁻ 靜電吸引", w * 0.12f, h * 0.42f, textPaint);

            linePaint.setColor(Color.parseColor("#CBD5E1"));
            c.drawLine(w * 0.08f, h * 0.54f, w * 0.92f, h * 0.54f, linePaint);

            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("2. 共價鍵 (共用電子對：非金屬＋非金屬)", w * 0.08f, h * 0.70f, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("H  :  O  :  H   (共用電子對達穩定八隅體)", w * 0.12f, h * 0.86f, textPaint);
        }

        private void drawChemEnergy(Canvas c, float w, float h) {
            float ox = w * 0.12f, oy = h * 0.84f;
            drawArrow(c, ox, oy, w * 0.90f, oy, Color.parseColor("#334155"));
            drawArrow(c, ox, oy, ox, h * 0.12f, Color.parseColor("#334155"));
            textPaint.setColor(Color.parseColor("#0F172A"));
            c.drawText("位能", ox - 45, h * 0.14f, textPaint);
            c.drawText("反應途徑", w * 0.78f, oy + 26, textPaint);

            Path curve = new Path();
            curve.moveTo(w * 0.16f, h * 0.45f);
            curve.lineTo(w * 0.28f, h * 0.45f);
            curve.quadTo(w * 0.48f, h * 0.08f, w * 0.66f, h * 0.72f);
            curve.lineTo(w * 0.84f, h * 0.72f);
            linePaint.setColor(Color.parseColor("#DC2626"));
            c.drawPath(curve, linePaint);

            Path cat = new Path();
            cat.moveTo(w * 0.28f, h * 0.45f);
            cat.quadTo(w * 0.48f, h * 0.24f, w * 0.66f, h * 0.72f);
            dashPaint.setColor(Color.parseColor("#16A34A"));
            c.drawPath(cat, dashPaint);

            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("活化能 Ea", w * 0.40f, h * 0.16f, textPaint);
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("加催化劑 (降低 Ea)", w * 0.42f, h * 0.36f, textPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("反應物", w * 0.16f, h * 0.40f, textPaint);
            c.drawText("產物 (ΔH < 0 放熱)", w * 0.66f, h * 0.66f, textPaint);
        }

        private void drawChemTitration(Canvas c, float w, float h) {
            float ox = w * 0.14f, oy = h * 0.84f;
            drawArrow(c, ox, oy, w * 0.88f, oy, Color.parseColor("#334155"));
            drawArrow(c, ox, oy, ox, h * 0.12f, Color.parseColor("#334155"));
            textPaint.setColor(Color.parseColor("#0F172A"));
            c.drawText("pH", ox - 38, h * 0.14f, textPaint);
            c.drawText("加入 NaOH 體積", w * 0.68f, oy + 26, textPaint);

            Path p = new Path();
            p.moveTo(ox + 10, h * 0.74f);
            p.lineTo(w * 0.45f, h * 0.68f);
            p.lineTo(w * 0.50f, h * 0.24f);
            p.lineTo(w * 0.82f, h * 0.20f);
            linePaint.setColor(Color.parseColor("#7C3AED"));
            c.drawPath(p, linePaint);

            fillPaint.setColor(Color.parseColor("#DC2626"));
            c.drawCircle(w * 0.475f, h * 0.46f, 8f, fillPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("當量點 (pH=7, H⁺=OH⁻)", w * 0.51f, h * 0.48f, textPaint);
        }

        private void drawChemBattery(Canvas c, float w, float h) {
            linePaint.setColor(Color.parseColor("#475569"));
            c.drawRect(w * 0.14f, h * 0.36f, w * 0.38f, h * 0.84f, linePaint);
            c.drawRect(w * 0.62f, h * 0.36f, w * 0.86f, h * 0.84f, linePaint);
            // 導線與電子流
            drawArrow(c, w * 0.26f, h * 0.20f, w * 0.74f, h * 0.20f, Color.parseColor("#EA580C"));
            linePaint.setColor(Color.parseColor("#EA580C"));
            c.drawLine(w * 0.26f, h * 0.20f, w * 0.26f, h * 0.65f, linePaint);
            c.drawLine(w * 0.74f, h * 0.20f, w * 0.74f, h * 0.65f, linePaint);
            // 鹽橋
            linePaint.setColor(Color.parseColor("#0F766E"));
            c.drawRect(w * 0.34f, h * 0.46f, w * 0.66f, h * 0.56f, linePaint);
            textPaint.setColor(Color.parseColor("#EA580C"));
            c.drawText("電子流 e⁻ (負極 Zn → 正極 Cu)", w * 0.28f, h * 0.14f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("鹽橋 (維持電中性)", w * 0.40f, h * 0.42f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("Zn→Zn²⁺+2e⁻", w * 0.15f, h * 0.76f, textPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("Cu²⁺+2e⁻→Cu", w * 0.63f, h * 0.76f, textPaint);
        }

        private void drawEarthPlate(Canvas c, float w, float h) {
            fillPaint.setColor(Color.parseColor("#BAE6FD"));
            c.drawRect(w * 0.05f, h * 0.36f, w * 0.45f, h * 0.50f, fillPaint);
            // 海洋板塊俯衝
            Path sub = new Path();
            sub.moveTo(w * 0.05f, h * 0.50f);
            sub.lineTo(w * 0.42f, h * 0.50f);
            sub.lineTo(w * 0.68f, h * 0.88f);
            sub.lineTo(w * 0.54f, h * 0.88f);
            sub.lineTo(w * 0.34f, h * 0.60f);
            sub.lineTo(w * 0.05f, h * 0.60f);
            sub.close();
            fillPaint.setColor(Color.parseColor("#475569"));
            c.drawPath(sub, fillPaint);
            // 大陸板塊＋火山弧
            Path cont = new Path();
            cont.moveTo(w * 0.42f, h * 0.48f);
            cont.lineTo(w * 0.58f, h * 0.42f);
            cont.lineTo(w * 0.64f, h * 0.22f);
            cont.lineTo(w * 0.70f, h * 0.42f);
            cont.lineTo(w * 0.94f, h * 0.42f);
            cont.lineTo(w * 0.94f, h * 0.72f);
            cont.lineTo(w * 0.60f, h * 0.72f);
            cont.close();
            fillPaint.setColor(Color.parseColor("#D6D3D1"));
            c.drawPath(cont, fillPaint);

            drawArrow(c, w * 0.14f, h * 0.55f, w * 0.30f, h * 0.55f, Color.WHITE);
            drawArrow(c, w * 0.86f, h * 0.55f, w * 0.70f, h * 0.55f, Color.parseColor("#1E293B"));
            textPaint.setColor(Color.parseColor("#0369A1"));
            c.drawText("琉球海溝", w * 0.34f, h * 0.33f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("火山弧 (如大屯火山)", w * 0.55f, h * 0.18f, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("海洋板塊隱沒 ↘ 深源地震帶", w * 0.10f, h * 0.82f, textPaint);
        }

        private void drawEarthFront(Canvas c, float w, float h) {
            // 冷空氣楔入
            Path cold = new Path();
            cold.moveTo(w * 0.06f, h * 0.84f);
            cold.lineTo(w * 0.54f, h * 0.84f);
            cold.quadTo(w * 0.40f, h * 0.44f, w * 0.06f, h * 0.42f);
            cold.close();
            fillPaint.setColor(Color.parseColor("#DBEAFE"));
            c.drawPath(cold, fillPaint);
            linePaint.setColor(Color.parseColor("#2563EB"));
            c.drawPath(cold, linePaint);

            // 積雨雲
            fillPaint.setColor(Color.parseColor("#CBD5E1"));
            c.drawCircle(w * 0.56f, h * 0.32f, 34f, fillPaint);
            c.drawCircle(w * 0.64f, h * 0.28f, 40f, fillPaint);
            c.drawCircle(w * 0.72f, h * 0.34f, 30f, fillPaint);

            drawArrow(c, w * 0.18f, h * 0.68f, w * 0.40f, h * 0.68f, Color.parseColor("#1D4ED8"));
            drawArrow(c, w * 0.76f, h * 0.74f, w * 0.58f, h * 0.46f, Color.parseColor("#DC2626"));
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("冷空氣強勢楔入", w * 0.12f, h * 0.58f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("暖空氣被迫急升 → 積雨雲雷陣雨", w * 0.48f, h * 0.16f, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("冷鋒過境後：氣溫降、氣壓升", w * 0.46f, h * 0.80f, textPaint);
        }

        private void drawEarthMoon(Canvas c, float w, float h) {
            fillPaint.setColor(Color.parseColor("#F59E0B"));
            c.drawCircle(w * 0.14f, h * 0.50f, 36f, fillPaint);
            textPaint.setColor(Color.parseColor("#B45309"));
            c.drawText("太陽", w * 0.10f, h * 0.82f, textPaint);

            float ex = w * 0.64f, ey = h * 0.50f;
            linePaint.setColor(Color.parseColor("#94A3B8"));
            c.drawCircle(ex, ey, 68f, linePaint);
            fillPaint.setColor(Color.parseColor("#2563EB"));
            c.drawCircle(ex, ey, 22f, fillPaint);

            fillPaint.setColor(Color.parseColor("#475569"));
            c.drawCircle(ex - 68f, ey, 11f, fillPaint); // 朔
            c.drawCircle(ex + 68f, ey, 11f, fillPaint); // 望
            c.drawCircle(ex, ey - 68f, 11f, fillPaint);
            c.drawCircle(ex, ey + 68f, 11f, fillPaint);

            textPaint.setColor(Color.parseColor("#1E3A8A"));
            c.drawText("地", ex - 10, ey + 8, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("初一(朔/日食)", ex - 140, ey - 18, textPaint);
            c.drawText("十五(望/月食)", ex + 74, ey + 8, textPaint);
            c.drawText("上弦/下弦", ex - 42, ey - 80, textPaint);
        }

        private void drawEarthRock(Canvas c, float w, float h) {
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("🔥 火成岩 (岩漿冷卻)", w * 0.34f, h * 0.22f, textPaint);
            textPaint.setColor(Color.parseColor("#0284C7"));
            c.drawText("🪨 沉積岩 (風化壓密)", w * 0.08f, h * 0.78f, textPaint);
            textPaint.setColor(Color.parseColor("#7C3AED"));
            c.drawText("💎 變質岩 (高溫高壓)", w * 0.58f, h * 0.78f, textPaint);

            drawArrow(c, w * 0.38f, h * 0.28f, w * 0.22f, h * 0.64f, Color.parseColor("#0284C7"));
            drawArrow(c, w * 0.38f, h * 0.75f, w * 0.55f, h * 0.75f, Color.parseColor("#7C3AED"));
            drawArrow(c, w * 0.72f, h * 0.64f, w * 0.56f, h * 0.28f, Color.parseColor("#DC2626"));
            textPaint.setColor(Color.parseColor("#475569"));
            c.drawText("三大岩類皆可互相轉化循環", w * 0.32f, h * 0.52f, textPaint);
        }

        private void drawGeoContour(Canvas c, float w, float h) {
            float cx = w * 0.36f, cy = h * 0.52f;
            linePaint.setColor(Color.parseColor("#92400E"));
            c.drawOval(cx - 110, cy - 68, cx + 110, cy + 68, linePaint);
            c.drawOval(cx - 82, cy - 50, cx + 76, cy + 50, linePaint);
            c.drawOval(cx - 52, cy - 32, cx + 44, cy + 32, linePaint);
            c.drawOval(cx - 24, cy - 16, cx + 18, cy + 16, linePaint);

            textPaint.setColor(Color.parseColor("#B45309"));
            c.drawText("▲ 山頂", cx - 32, cy + 8, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("線密 = 陡坡", w * 0.58f, h * 0.30f, textPaint);
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("線疏 = 緩坡", w * 0.58f, h * 0.52f, textPaint);
            textPaint.setColor(Color.parseColor("#0284C7"));
            c.drawText("V 字尖端指高處 = 河谷", w * 0.58f, h * 0.74f, textPaint);
        }

        private void drawGeoWind(Canvas c, float w, float h) {
            float lx = w * 0.14f, rx = w * 0.86f;
            linePaint.setColor(Color.parseColor("#DC2626"));
            c.drawLine(lx, h * 0.75f, rx, h * 0.75f, linePaint); // 0°
            linePaint.setColor(Color.parseColor("#D97706"));
            c.drawLine(lx, h * 0.48f, rx, h * 0.48f, linePaint); // 30°N
            linePaint.setColor(Color.parseColor("#0284C7"));
            c.drawLine(lx, h * 0.22f, rx, h * 0.22f, linePaint); // 60°N

            drawArrow(c, w * 0.58f, h * 0.56f, w * 0.42f, h * 0.68f, Color.parseColor("#0F766E"));
            drawArrow(c, w * 0.42f, h * 0.42f, w * 0.58f, h * 0.28f, Color.parseColor("#2563EB"));

            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("0° 赤道低壓帶 (上升多雨)", lx, h * 0.88f, textPaint);
            textPaint.setColor(Color.parseColor("#B45309"));
            c.drawText("30°N 副熱帶高壓 (下沉乾燥沙漠)", lx, h * 0.45f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("東北信風 ↙", w * 0.62f, h * 0.64f, textPaint);
            textPaint.setColor(Color.parseColor("#2563EB"));
            c.drawText("盛行西風 ↗", w * 0.62f, h * 0.36f, textPaint);
        }

        private void drawGeoClimate(Canvas c, float w, float h) {
            // 左：夏雨型 (季風) vs 右：冬雨型 (地中海)
            textPaint.setColor(Color.parseColor("#0369A1"));
            c.drawText("季風氣候 (夏雨冬乾)", w * 0.08f, h * 0.16f, textPaint);
            fillPaint.setColor(Color.parseColor("#38BDF8"));
            c.drawRect(w * 0.10f, h * 0.72f, w * 0.16f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.20f, h * 0.34f, w * 0.26f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.30f, h * 0.40f, w * 0.36f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.38f, h * 0.74f, w * 0.44f, h * 0.84f, fillPaint);

            textPaint.setColor(Color.parseColor("#EA580C"));
            c.drawText("地中海氣候 (夏乾冬雨)", w * 0.54f, h * 0.16f, textPaint);
            fillPaint.setColor(Color.parseColor("#FB923C"));
            c.drawRect(w * 0.56f, h * 0.42f, w * 0.62f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.66f, h * 0.78f, w * 0.72f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.76f, h * 0.76f, w * 0.82f, h * 0.84f, fillPaint);
            c.drawRect(w * 0.84f, h * 0.44f, w * 0.90f, h * 0.84f, fillPaint);

            textPaint.setColor(Color.parseColor("#475569"));
            c.drawText("1月   7月(高)   12月", w * 0.10f, h * 0.94f, textPaint);
            c.drawText("1月   7月(乾)   12月", w * 0.56f, h * 0.94f, textPaint);
        }

        private void drawGeoRiver(Canvas c, float w, float h) {
            Path river = new Path();
            river.moveTo(w * 0.10f, h * 0.20f);
            river.lineTo(w * 0.36f, h * 0.48f);
            river.quadTo(w * 0.54f, h * 0.72f, w * 0.70f, h * 0.58f);
            river.quadTo(w * 0.82f, h * 0.46f, w * 0.92f, h * 0.68f);
            linePaint.setColor(Color.parseColor("#0284C7"));
            c.drawPath(river, linePaint);

            textPaint.setColor(Color.parseColor("#78350F"));
            c.drawText("上游 V 形谷 (下切侵蝕)", w * 0.08f, h * 0.16f, textPaint);
            textPaint.setColor(Color.parseColor("#D97706"));
            c.drawText("出山口沖積扇 (坡降泥沙堆積)", w * 0.22f, h * 0.68f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("下游曲流 (側蝕堆積)", w * 0.60f, h * 0.40f, textPaint);
        }

        private void drawHistTwTimeline(Canvas c, float w, float h) {
            drawArrow(c, w * 0.06f, h * 0.50f, w * 0.94f, h * 0.50f, Color.parseColor("#1E3A8A"));
            float[] xs = {w * 0.12f, w * 0.28f, w * 0.44f, w * 0.60f, w * 0.76f, w * 0.90f};
            String[] yr = {"原住民", "1624 荷西", "1662 明鄭", "1683 清領", "1895 日治", "1945 戰後"};
            String[] desc = {"南島部落", "大員貿易", "軍屯拓墾", "開港建省", "專賣建設", "解嚴直選"};
            for (int i = 0; i < xs.length; i++) {
                fillPaint.setColor(Color.parseColor(i % 2 == 0 ? "#2563EB" : "#0F766E"));
                c.drawCircle(xs[i], h * 0.50f, 10f, fillPaint);
                textPaint.setColor(Color.parseColor("#0F172A"));
                c.drawText(yr[i], xs[i] - 42, h * (i % 2 == 0 ? 0.30f : 0.76f), textPaint);
                textPaint.setColor(Color.parseColor("#475569"));
                c.drawText(desc[i], xs[i] - 36, h * (i % 2 == 0 ? 0.40f : 0.88f), textPaint);
            }
        }

        private void drawHistEastAsia(Canvas c, float w, float h) {
            drawArrow(c, w * 0.06f, h * 0.50f, w * 0.94f, h * 0.50f, Color.parseColor("#7C2D12"));
            float[] xs = {w * 0.14f, w * 0.34f, w * 0.54f, w * 0.72f, w * 0.88f};
            String[] era = {"秦漢帝國", "唐宋變革", "1840 鴉片", "1868 明治", "1911 辛亥"};
            String[] desc = {"郡縣/儒術", "交子/夜市", "洋務自強", "廢藩西化", "共和建立"};
            for (int i = 0; i < xs.length; i++) {
                fillPaint.setColor(Color.parseColor("#B45309"));
                c.drawCircle(xs[i], h * 0.50f, 10f, fillPaint);
                textPaint.setColor(Color.parseColor("#78350F"));
                c.drawText(era[i], xs[i] - 42, h * (i % 2 == 0 ? 0.28f : 0.76f), textPaint);
                textPaint.setColor(Color.parseColor("#475569"));
                c.drawText(desc[i], xs[i] - 38, h * (i % 2 == 0 ? 0.38f : 0.88f), textPaint);
            }
        }

        private void drawHistColdWar(Canvas c, float w, float h) {
            fillPaint.setColor(Color.parseColor("#DBEAFE"));
            c.drawRect(w * 0.06f, h * 0.16f, w * 0.44f, h * 0.84f, fillPaint);
            fillPaint.setColor(Color.parseColor("#FEE2E2"));
            c.drawRect(w * 0.56f, h * 0.16f, w * 0.94f, h * 0.84f, fillPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("🇺🇸 民主資本陣營 (北約)", w * 0.09f, h * 0.32f, textPaint);
            c.drawText("韓戰協防 / 美援台灣", w * 0.10f, h * 0.54f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("☭ 共產極權陣營 (華約)", w * 0.58f, h * 0.32f, textPaint);
            c.drawText("蘇聯 / 東歐 / 代理戰爭", w * 0.59f, h * 0.54f, textPaint);
            textPaint.setColor(Color.parseColor("#334155"));
            c.drawText("⚡ 1945–1991 冷戰對峙與全球化重組", w * 0.24f, h * 0.78f, textPaint);
        }

        private void drawCivSupplyDemand(Canvas c, float w, float h) {
            float ox = w * 0.16f, oy = h * 0.84f;
            drawArrow(c, ox, oy, w * 0.84f, oy, Color.parseColor("#334155"));
            drawArrow(c, ox, oy, ox, h * 0.12f, Color.parseColor("#334155"));
            textPaint.setColor(Color.parseColor("#0F172A"));
            c.drawText("價格 P", ox - 68, h * 0.18f, textPaint);
            c.drawText("數量 Q", w * 0.80f, oy + 26, textPaint);

            linePaint.setColor(Color.parseColor("#DC2626"));
            c.drawLine(w * 0.24f, h * 0.24f, w * 0.74f, h * 0.76f, linePaint); // D
            linePaint.setColor(Color.parseColor("#16A34A"));
            c.drawLine(w * 0.24f, h * 0.76f, w * 0.74f, h * 0.24f, linePaint); // S

            dashPaint.setColor(Color.parseColor("#EA580C"));
            c.drawLine(ox, h * 0.64f, w * 0.76f, h * 0.64f, dashPaint); // 價格上限
            fillPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawCircle(w * 0.49f, h * 0.50f, 8f, fillPaint);

            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("需求線 D", w * 0.72f, h * 0.74f, textPaint);
            textPaint.setColor(Color.parseColor("#16A34A"));
            c.drawText("供給線 S", w * 0.72f, h * 0.24f, textPaint);
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("均衡點 E", w * 0.51f, h * 0.48f, textPaint);
            textPaint.setColor(Color.parseColor("#EA580C"));
            c.drawText("價格上限 → 供不應求(缺貨)", w * 0.30f, h * 0.72f, textPaint);
        }

        private void drawCivGovCheck(Canvas c, float w, float h) {
            linePaint.setColor(Color.parseColor("#1E3A8A"));
            c.drawRect(w * 0.08f, h * 0.22f, w * 0.34f, h * 0.48f, linePaint);
            c.drawRect(w * 0.62f, h * 0.22f, w * 0.92f, h * 0.48f, linePaint);
            c.drawRect(w * 0.34f, h * 0.64f, w * 0.66f, h * 0.88f, linePaint);

            drawArrow(c, w * 0.35f, h * 0.30f, w * 0.60f, h * 0.30f, Color.parseColor("#EA580C"));
            drawArrow(c, w * 0.60f, h * 0.42f, w * 0.35f, h * 0.42f, Color.parseColor("#0F766E"));

            textPaint.setColor(Color.parseColor("#1E3A8A"));
            c.drawText("行政院 (執行)", w * 0.11f, h * 0.38f, textPaint);
            c.drawText("立法院 (立法/預算)", w * 0.64f, h * 0.38f, textPaint);
            c.drawText("司法院憲法法庭 (違憲審查)", w * 0.35f, h * 0.79f, textPaint);
            textPaint.setColor(Color.parseColor("#EA580C"));
            c.drawText("覆議 ➡", w * 0.44f, h * 0.25f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("⬅ 不信任案", w * 0.40f, h * 0.56f, textPaint);
        }

        private void drawCivLawFlow(Canvas c, float w, float h) {
            textPaint.setColor(Color.parseColor("#1D4ED8"));
            c.drawText("1. 民法 (私權糾紛/契約)：調解 ➔ 民事訴訟 (不告不理)", w * 0.08f, h * 0.26f, textPaint);
            textPaint.setColor(Color.parseColor("#DC2626"));
            c.drawText("2. 刑法 (犯罪/罪刑法定)：警察偵查 ➔ 檢察官起訴 ➔ 判刑", w * 0.08f, h * 0.54f, textPaint);
            textPaint.setColor(Color.parseColor("#0F766E"));
            c.drawText("3. 行政法 (不服罰單處分)：訴願 (原機關上級) ➔ 行政訴訟", w * 0.08f, h * 0.82f, textPaint);
        }
    }
}
