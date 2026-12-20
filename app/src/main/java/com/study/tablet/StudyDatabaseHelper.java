package com.study.tablet;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 離線學習資料庫：支援高中三年 10 科（國、英、數、物、化、生、地科、歷、地、公）與年級分類（高一/高二/高三）。
 * 所有查詢與寫入皆採用參數化操作，防止 SQL Injection。
 */
public class StudyDatabaseHelper extends SQLiteOpenHelper {

    private static final String DB_NAME = "study_tablet.db";
    private static final int DB_VERSION = 27;
    private final Context appContext;

    public static class Lesson {
        public long id;
        public String subject;
        public String grade;
        public String unit;
        public String title;
        public String content;
        public String keyPoints;
    }

    public static class VocabEntry {
        public String word;
        public String pos;
        public String phonetic;
        public String meaningZh;
        public String exampleEn;
        public String exampleZh;
    }

    public static class MathProblem {
        public long id;
        public String topic;
        public String question;
        public String hint1;
        public String hint2;
        public String solution;
        public String answer;
    }

    public static class QuizQuestion {
        public long id;
        public String subject;
        public String grade;
        public String question;
        public String optA;
        public String optB;
        public String optC;
        public String optD;
        public String correctOpt;
        public String explanation;
    }

    public StudyDatabaseHelper(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
        this.appContext = context.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS lessons ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "subject TEXT NOT NULL,"
                + "grade TEXT NOT NULL DEFAULT '高一',"
                + "unit TEXT NOT NULL,"
                + "title TEXT NOT NULL,"
                + "content TEXT NOT NULL,"
                + "key_points TEXT NOT NULL,"
                + "UNIQUE(subject, title))");

        db.execSQL("CREATE TABLE IF NOT EXISTS vocab ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "word TEXT NOT NULL UNIQUE,"
                + "pos TEXT NOT NULL,"
                + "phonetic TEXT NOT NULL,"
                + "meaning_zh TEXT NOT NULL,"
                + "example_en TEXT NOT NULL,"
                + "example_zh TEXT NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS math_problems ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "topic TEXT NOT NULL,"
                + "question TEXT NOT NULL UNIQUE,"
                + "hint1 TEXT NOT NULL,"
                + "hint2 TEXT NOT NULL,"
                + "solution TEXT NOT NULL,"
                + "answer TEXT NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS quiz_questions ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "subject TEXT NOT NULL,"
                + "grade TEXT NOT NULL DEFAULT '高一',"
                + "question TEXT NOT NULL UNIQUE,"
                + "opt_a TEXT NOT NULL,"
                + "opt_b TEXT NOT NULL,"
                + "opt_c TEXT NOT NULL,"
                + "opt_d TEXT NOT NULL,"
                + "correct_opt TEXT NOT NULL,"
                + "explanation TEXT NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS study_logs ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "log_date TEXT NOT NULL,"
                + "subject TEXT NOT NULL,"
                + "activity_type TEXT NOT NULL,"
                + "detail TEXT NOT NULL,"
                + "duration_sec INTEGER NOT NULL DEFAULT 0,"
                + "is_correct INTEGER NOT NULL DEFAULT -1,"
                + "created_at INTEGER NOT NULL)");

        seedInitialData(db);
        seedFromAssets(db);
        createGamifyTablesAndSeed(db);
        createLessonProgressTable(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE lessons ADD COLUMN grade TEXT NOT NULL DEFAULT '高一'");
            } catch (Exception ignored) {
            }
            try {
                db.execSQL("ALTER TABLE quiz_questions ADD COLUMN grade TEXT NOT NULL DEFAULT '高一'");
            } catch (Exception ignored) {
            }
            seedInitialData(db);
        }
        if (oldVersion < 7) {
            seedFromAssets(db);
        }
        if (oldVersion < 8) {
            db.execSQL("CREATE TABLE IF NOT EXISTS study_logs ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "log_date TEXT NOT NULL,"
                    + "subject TEXT NOT NULL,"
                    + "activity_type TEXT NOT NULL,"
                    + "detail TEXT NOT NULL,"
                    + "duration_sec INTEGER NOT NULL DEFAULT 0,"
                    + "is_correct INTEGER NOT NULL DEFAULT -1,"
                    + "created_at INTEGER NOT NULL)");
        }
        if (oldVersion < 27) {
            db.execSQL("DELETE FROM lessons WHERE unit LIKE '%CEEC%' OR title LIKE '%正式試題與官方答案%'");
            createLessonProgressTable(db);
            seedFromAssets(db);
        }
        if (oldVersion < 21) {
            createGamifyTablesAndSeed(db);
        }
    }

    private void seedFromAssets(SQLiteDatabase db) {
        try (InputStream is = appContext.getAssets().open("curriculum_seed.json");
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            JSONObject root = new JSONObject(sb.toString());
            upsertFromJson(db, root, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {
            // 若無 assets 檔案則維持內建基礎種子資料
        }
    }

    private void seedInitialData(SQLiteDatabase db) {
        // 1. 國文（高一～高三）
        insertLesson(db, "國文", "高一", "核心古文", "韓愈〈師說〉精讀與字義",
                "古之學者必有師。師者，所以傳道、受業、解惑也。\n"
                + "人非生而知之者，孰能無惑？惑而不從師，其為惑也，終不解矣。\n\n"
                + "生乎吾前，其聞道也，固先乎吾，吾從而師之；生乎吾後，其聞道也，亦先乎吾，吾從而師之。\n"
                + "吾師道也，夫庸知其年之先後生於吾乎？是故無貴無賤，無長無少，道之所存，師之所存也。",
                "【核心主旨】破除當時士大夫恥於從師的積習，提出「道之所存，師之所存」的擇師標準。\n"
                + "• 所以：用來……的方法（非現代的因果連詞）。\n"
                + "• 受業：傳授學業（「受」通「授」）。\n"
                + "• 師之：以之為師（名詞轉品為意動動詞）。");

        insertLesson(db, "國文", "高二", "核心古文", "諸葛亮〈出師表〉重點解析",
                "先帝創業未半，而中道崩殂；今天下三分，益州疲弊，此誠危急存亡之秋也。\n"
                + "然侍衛之臣，不懈於內；忠志之士，忘身於外者，蓋追先帝之殊遇，欲報之於陛下也。\n"
                + "誠宜開張聖聽，以光先帝遺德，恢弘志士之氣；不宜妄自菲薄，引喻失義，以塞忠諫之路也。",
                "【核心主旨】勸勉後主劉禪親賢臣、遠小人，廣開言路以繼承先帝遺志。\n"
                + "• 秋：關鍵時刻。 • 蓋：大概、原來是。\n"
                + "• 妄自菲薄：過分看輕自己。 • 引喻失義：說話不合道理。");

        insertLesson(db, "國文", "高三", "應用與寫作", "現代文學與國寫知性統整",
                "學測國語文寫作測驗分為「知性題」與「情意題」：\n"
                + "1. 知性題：強調資料判讀、正反立場論述與邏輯推演，首段宜明確表態，中段以具體例證支撐。\n"
                + "2. 情意題：強調經驗感受與生命體悟，善用「感官摹寫」與「以小見大」的象徵手法。",
                "【國寫高分關鍵】\n• 知性題避免空泛抒情，務必緊扣題幹數據或圖表條件。\n• 情意題避免流水帳，聚焦單一深刻場景與心境轉折。");

        // 2. 英文（高一～高三）
        insertLesson(db, "英文", "高一", "基礎文法", "五大基本句型與時態總整理",
                "1. S + V / S + V + SC / S + V + O / S + V + IO + DO / S + V + O + OC\n"
                + "2. 現在完成式 (have/has + V-pp)：表示從過去持續到現在的動作或經驗。\n"
                + "3. 過去完成式 (had + V-pp)：表示「過去的過去」，常用於比對兩個過去事件先後順序。",
                "【必考提醒】\n• 感官動詞 (see/hear/watch) 與使役動詞 (make/have/let) 後接原形或分詞補語的區別。");

        insertLesson(db, "英文", "高二", "閱讀與文法", "關係代名詞與分詞構句解析",
                "1. 非限定用法 (Non-defining Relative Clause)：\n"
                + "   My brother, who lives in Taipei, is an engineer. (逗號後不可使用 that)\n\n"
                + "2. 分詞構句 (Participle Construction)：\n"
                + "   Because she felt tired -> Feeling tired, she went to bed early.\n\n"
                + "3. 獨立分詞構句（主詞不同時保留主詞）：\n"
                + "   Weather permitting, we will go hiking tomorrow.",
                "【學測高頻考點】\n• 分詞構句先判斷「主詞與動詞為主動(V-ing)或被動(V-pp)」。\n• 可使用右側「英漢翻譯」練習句子解析。");

        insertLesson(db, "英文", "高三", "高階寫作", "假設語氣與倒裝句型",
                "1. 與過去事實相反：If + S + had + V-pp ..., S + would/could + have + V-pp.\n"
                + "2. 倒裝省略 If：Had he studied harder, he would have passed.\n"
                + "3. 否定副詞放句首倒裝：Never have I seen such a magnificent view.",
                "【作文加分技巧】\n• 善用 Were it not for... / Had it not been for... 替換一般 If 子句。");

        // 3. 數學（高一～高三）
        insertLesson(db, "數學", "高一", "數與式／多項式", "指對數與餘式定理",
                "1. 餘式定理：多項式 f(x) 除以 (x - a) 的餘式為 f(a)。\n"
                + "2. 指數律：a^m · a^n = a^(m+n)，(a^m)^n = a^(mn)。\n"
                + "3. 對數換底公式：log_a(b) = log_c(b) / log_c(a)，真數必大於 0，底數大於 0 且不等於 1。",
                "【解題策略】\n• 遇到對數方程式，第一步務必先寫下「真數 > 0」的限制範圍！");

        insertLesson(db, "數學", "高二", "三角與向量", "正弦定理、餘弦定理與向量內積",
                "1. 正弦定理：a / sinA = b / sinB = c / sinC = 2R\n"
                + "2. 餘弦定理：c² = a² + b² - 2ab cosC\n"
                + "3. 向量內積：u · v = |u||v|cosθ = x₁x₂ + y₁y₂ (+ z₁z₂)",
                "【解題策略】\n• 已知三邊或兩邊一夾角用餘弦；已知外接圓半徑或兩角一邊用正弦。\n• 可切換右側「數學解題教學」練習分步演練。");

        insertLesson(db, "數學", "高三", "選修微積分", "導數、切線斜率與極值應用",
                "1. 導數定義：f'(a) = lim(h→0) [f(a+h) - f(a)] / h，幾何意義為曲線 y=f(x) 在 x=a 處的切線斜率。\n"
                + "2. 多項式微分：(x^n)' = n·x^(n-1)。\n"
                + "3. 極值判定：令 f'(x) = 0 找臨界點，並檢查前後導數正負變化（+轉-為極大，-轉+為極小）。",
                "【選修數甲重點】\n• 反曲點需檢查二階導數 f''(x) = 0 且左右凹凸性改變。");

        // 4. 物理（高一～高三）
        insertLesson(db, "物理", "高一", "必修物理", "牛頓運動定律與萬有引力",
                "1. 牛頓第一定律（慣性）：合外力為零時，靜者恆靜、動者恆作等速度直線運動。\n"
                + "2. 牛頓第二定律：F = ma（加速度方向與合外力方向相同）。\n"
                + "3. 萬有引力：F = G·M·m / r²，行星繞日週期平方與平均軌道半徑立方成正比（克卜勒第三定律 T² ∝ r³）。",
                "【解題關鍵】\n• 先畫出受力分析圖（FBD），再沿運動方向與垂直方向分解力。");

        insertLesson(db, "物理", "高二", "力學與能量", "動量守恆與功能定理",
                "1. 動量 p = mv，系統不受外力（或合外力為零）時，總動量守恆。\n"
                + "2. 功能定理：合力所作的總功等於物體動能的變化量（W_net = ΔK）。\n"
                + "3. 力學能守恆：僅受保守力（如重力、彈力）作功時，動能與位能總和維持定值。",
                "【易錯提醒】\n• 非彈性碰撞過程中「動量守恆」，但「總動能不守恆」（部分轉為熱能或形變）。");

        insertLesson(db, "物理", "高三", "電磁與近代物理", "法拉第電磁感應與光電效應",
                "1. 法拉第定律：感應電動勢 ε = -N (ΔΦ_B / Δt)，冷次定律指出感應電流總是抵抗磁通量的變化。\n"
                + "2. 光電效應（愛因斯坦光子論）：光子能量 E = hf，唯有入射光頻率大於底限頻率 f₀ 才能打出光電子，且最大動能 K_max = hf - W。",
                "【觀念核心】\n• 光電效應中，增加光強度只會增加光電子數目（光電流），不會增加單一光電子最大動能。");

        // 5. 化學（高一～高三）
        insertLesson(db, "化學", "高一", "必修化學", "莫耳數、化學計量與溶液濃度",
                "1. 莫耳數 n = 質量(g) / 莫耳質量(g/mol) = 粒子數 / (6.02×10²³)。\n"
                + "2. 體積莫耳濃度 M = 溶質莫耳數 / 溶液總體積(L)。\n"
                + "3. 稀釋前後溶質莫耳數不變：M₁V₁ = M₂V₂。",
                "【計算要訣】\n• 寫出平衡反應式後，反應係數比 ＝ 參與反應的莫耳數比。");

        insertLesson(db, "化學", "高二", "反應速率與平衡", "勒沙特列原理與化學平衡",
                "當可逆反應達成平衡時，若改變溫度、壓力或濃度等條件，平衡將向「抵銷此改變」的方向移動：\n"
                + "• 升溫：向吸熱反應方向移動。\n"
                + "• 加壓（縮小體積）：向氣體總莫耳數較少的一方移動。\n"
                + "• 加入催化劑：同時加快正逆反應速率，不改變平衡常數 K 與產率。",
                "【學測/分科必考】\n• 平衡常數 K 只受「溫度」影響，濃度與壓力改變不會改變 K 值。");

        insertLesson(db, "化學", "高三", "選修有機與電化學", "氧化還原與電池電動勢",
                "1. 陽極（負極）發生「氧化反應」（失去電子）；陰極（正極）發生「還原反應」（得到電子）。\n"
                + "2. 標準電池電位 E°_cell = E°_還原(陰極) - E°_還原(陽極)，當 E°_cell > 0 時反應可自發進行。",
                "【記憶口訣】\n• 陽氧陰還（陽極氧化、陰極還原），電子由陽極經外電路流向陰極。");

        // 6. 生物（高一～高三）
        insertLesson(db, "生物", "高一", "細胞與遺傳", "有絲分裂、減數分裂與中心法則",
                "1. 有絲分裂：產生兩個與母細胞染色體套數相同的體細胞（2n → 2n）。\n"
                + "2. 減數分裂：染色體複製一次、細胞分裂兩次，產生四個單套配子（2n → n），同源染色體聯會互換發生於第一減數分裂前期。\n"
                + "3. 遺傳中心法則：DNA —(轉錄)→ mRNA —(轉譯)→ 蛋白質。",
                "【比較重點】\n• 姐妹染色分體分離發生於有絲分裂後期與減數分裂 II 後期；同源染色體分離發生於減數分裂 I 後期。");

        insertLesson(db, "生物", "高二", "動物生理", "神經傳導與內分泌調節",
                "1. 動作電位：去極化（Na⁺ 通道開啟大量內流）→ 再極化（K⁺ 通道開啟外流）。\n"
                + "2. 血糖恆定：胰島素（降血糖，促進肝醣合成）與升糖素（升血糖，促進肝醣分解）相互拮抗。",
                "【考點提醒】\n• 神經衝動在神經元內為「電訊號」，在突觸間隙則透過神經傳遞物質進行「化學訊號」傳遞。");

        insertLesson(db, "生物", "高三", "植物與生態", "光合作用（光反應與碳反應）",
                "1. 光反應（葉綠體類囊體膜）：水光解產生 O₂、ATP 與 NADPH。\n"
                + "2. 碳反應／卡爾文循環（葉綠體基質）：固定 CO₂，消耗 ATP 與 NADPH 合成三碳糖（G3P）。",
                "【場所與產物】\n• 記住：光反應在膜上產能量載體，碳反應在基質固定二氧化碳。");

        // 7. 地科（高一～高三）
        insertLesson(db, "地科", "高一", "地質與板塊", "板塊邊界類型與地貌特徵",
                "1. 張裂性板塊邊界：中洋脊、裂谷，伴隨淺源地震與玄武岩質岩漿。\n"
                + "2. 聚合性板塊邊界：海溝、島弧、褶曲山脈，具淺中深源地震（台灣即位於菲律賓海板塊與歐亞板塊聚合處）。\n"
                + "3. 錯動性板塊邊界：水平錯動，無火山活動，多淺源地震。",
                "【地科必考比較】\n• 隱沒帶（班尼奧夫帶）才有「深源地震」與「安山岩質火山弧」。");

        insertLesson(db, "地科", "高二", "天文與大氣", "赫羅圖 (H-R Diagram) 與恆星演化",
                "赫羅圖橫軸為表面溫度（左高右低：O B A F G K M），縱軸為光度或絕對星等（上亮下暗）。\n"
                + "• 主序星帶：核心氫融合為氦，質量越大壽命越短。\n"
                + "• 紅巨星：右上角（低溫但半徑極大故高光度）；白矮星：左下角（高溫但半徑小故低光度）。",
                "【公式提醒】\n• m - M = 5 log(d) - 5（d 為秒差距 pc），星等差 5 等亮度差 100 倍。");

        insertLesson(db, "地科", "高三", "海洋與氣候變遷", "聖嬰現象與全球暖化",
                "正常年東風吹拂使西太平洋暖水堆積、東太平洋（秘魯沿岸）有冷湧升流帶來豐富漁獲。\n"
                + "聖嬰年（El Niño）東風減弱，赤道東太平洋海水異常增溫、秘魯漁獲減少，印尼與澳洲易發生乾旱。",
                "【大氣海洋交互作用】\n• 聖嬰年台灣冬季通常偏暖，隔年春雨可能偏多或颱風生成位置偏東。");

        // 8. 歷史（高一～高三）
        insertLesson(db, "歷史", "高一", "台灣史", "荷西時期至日治時期台灣社會變遷",
                "1. 荷治時期（1624-1662）：大員為東亞轉口貿易據點，引進漢人開墾與新港文書。\n"
                + "2. 清領時期：開港通商後（1860）茶、糖、樟腦成為出口大宗，經濟重心北移。\n"
                + "3. 日治時期：歷經無方針→內地延長→皇民化三階段，基礎建設與現代衛生教育建立，同時伴隨林獻堂、蔣渭水等人的台灣議會設置請願運動。",
                "【時序重點】\n• 1921 年台灣文化協會成立，是日治時期非武裝抗日與啟蒙運動的核心。");

        insertLesson(db, "歷史", "高二", "中國史", "宋明商業革命與近代變法維新",
                "1. 唐宋變革：宋代打破坊市制度、出現交子（紙幣），海外貿易興盛。\n"
                + "2. 晚清自強與維新：甲午戰敗後，康有為、梁啟超發動戊戌變法；1911 年辛亥革命推翻帝制建立民國。",
                "【考點整理】\n• 注意「器物（自強）→ 制度（戊戌／立憲）→ 思想文化（新文化運動）」的近代化層次。");

        insertLesson(db, "歷史", "高三", "世界史", "工業革命、兩次大戰與冷戰格局",
                "1. 工業革命（18 世紀英國起）：蒸汽機帶動工廠制度與都市化，促成帝國主義殖民擴張。\n"
                + "2. 二戰後冷戰（1947-1991）：以美蘇為首形成北約（NATO）與華沙公約組織對峙，直到 1991 年蘇聯解體。",
                "【跨區域連結】\n• 1950 年韓戰爆發促使美國第七艦隊協防台灣海峽，將台灣納入美蘇冷戰圍堵體系。");

        // 9. 地理（高一～高三）
        insertLesson(db, "地理", "高一", "地理技能與地形", "GIS 空間分析與河海地形",
                "1. 地理資訊系統（GIS）：包含空間資料（點、線、面向量資料與網格資料）與屬性資料，常用疊圖分析與環域分析。\n"
                + "2. 河流地形：上游V型谷、出山谷形成沖積扇、中下游曲流（凹岸侵蝕、凸岸堆積）與牛軛湖。",
                "【實務應用】\n• 淹水潛勢區與人口密度圖適合使用「疊圖分析」；學校周邊 500 公尺限設網咖則用「環域分析」。");

        insertLesson(db, "地理", "高二", "區域地理", "東南亞與東亞產業分工",
                "1. 東南亞：位於歐亞與印澳板塊交界，屬熱帶季風與熱帶雨林氣候，近年承接全球製造業轉移（東協十國）。\n"
                + "2. 東亞雁行理論與全球價值鏈：日、韓、台掌握關鍵零組件與半導體研發，東南亞與中國大陸負責組裝或市場。",
                "【氣候判讀】\n• 熱帶雨林氣候全年高溫多雨（對流雨）；熱帶季風氣候有明顯乾濕季。");

        insertLesson(db, "地理", "高三", "應用地理", "中地理論與都市化問題",
                "1. 克里斯徒勒中地理論：商品圈（消費者願意移動的最大距離）需大於等於商閾（維持營運的最小市場人口）。\n"
                + "2. 高階中地（如百貨公司、醫學中心）數量少、服務範圍大；低階中地（如便利商店）數量多、服務範圍小。",
                "【觀念釐清】\n• 交通革新會擴大商品圈範圍，可能導致低階中地被鄰近高階中地取代。");

        // 10. 公民（高一～高三）
        insertLesson(db, "公民", "高一", "社會與政治", "基本人權、憲政體制與選舉制度",
                "1. 基本權限制原則（憲法第 23 條）：須符合法律保留原則與比例原則（適當性、必要性、衡平性）。\n"
                + "2. 我國立法委員選舉採「單一選區兩票制」（區域立委採相對多數決、不分區依政黨得票率分配，門檻 5%）。",
                "【高頻考題】\n• 比例原則三子原則：適當（有助目的）→ 必要（最小侵害）→ 衡平（利益大於損害）。");

        insertLesson(db, "公民", "高二", "法律生活", "民法行為能力與刑法罪刑法定",
                "1. 民法行為能力：未滿 7 歲為無行為能力人；滿 7 歲未滿 18 歲為限制行為能力人（純獲法律上利益例外有效）；滿 18 歲為完全行為能力人。\n"
                + "2. 刑法罪刑法定原則：行為之處罰，以行為時之法律有明文規定者為限（禁止類推適用、禁止溯及既往）。",
                "【修法重點】\n• 台灣民法成年年齡已下修為 18 歲，與刑法完全責任年齡一致。");

        insertLesson(db, "公民", "高三", "經濟學與全球化", "供需均衡、機會成本與外部性",
                "1. 機會成本：做選擇時所放棄的所有選項中「價值最高者」。\n"
                + "2. 外部性：外部成本（如工廠排污未計入售價）會導致市場過度生產；外部效益（如施打疫苗）則導致生產不足，需政府課稅或補貼矯正。",
                "【圖形判斷】\n• 需求量變動是「沿著線移動」（價格改變）；需求變動是「整條線左右平移」（所得、偏好、替代品價格改變）。");

        // 離線英漢字典種子資料
        insertVocab(db, "analyze", "v.", "/ˈæn.ə.laɪz/", "分析；解析",
                "Students should analyze the problem step by step.", "學生應該一步一步分析這個問題。");
        insertVocab(db, "hypothesis", "n.", "/haɪˈpɒθ.ə.sɪs/", "假說；假設",
                "Scientists test their hypothesis through experiments.", "科學家透過實驗來驗證他們的假說。");
        insertVocab(db, "significant", "adj.", "/sɪɡˈnɪf.ɪ.kənt/", "重大的；顯著的",
                "There was a significant change in global temperature.", "全球氣溫出現了顯著的變化。");
        insertVocab(db, "sustainable", "adj.", "/səˈsteɪ.nə.bəl/", "永續的；可持續的",
                "Solar power is a sustainable source of energy.", "太陽能是一種永續的能源。");
        insertVocab(db, "perspective", "n.", "/pəˈspek.tɪv/", "觀點；視角",
                "Reading history gives us a broader perspective.", "閱讀歷史能給我們更寬廣的視角。");
        insertVocab(db, "consequence", "n.", "/ˈkɒn.sɪ.kwəns/", "結果；後果",
                "Every choice we make has its own consequence.", "我們做的每個選擇都有其後果。");
        insertVocab(db, "phenomenon", "n.", "/fəˈnɒm.ɪ.nən/", "現象",
                "El Nino is a well-known climate phenomenon.", "聖嬰現象是一個著名的氣候現象。");
        insertVocab(db, "determine", "v.", "/dɪˈtɜː.mɪn/", "決定；測定",
                "We can determine the star's temperature from its color.", "我們可以從恆星的顏色測定其溫度。");
        insertVocab(db, "equation", "n.", "/ɪˈkweɪ.ʒən/", "方程式；等式",
                "Solve the quadratic equation for x.", "求解這個一元二次方程式的 x。");
        insertVocab(db, "comprehensive", "adj.", "/ˌkɒm.prɪˈhen.sɪv/", "全面的；綜合的",
                "The textbook provides a comprehensive review of Earth science.", "這本教科書提供了地科的全面複習。");

        // 離線數學解題教學題庫
        insertMathProblem(db, "三角函數",
                "在 △ABC 中，已知 a = 5，b = 7，cosC = 1/7，求邊長 c 及 △ABC 的面積。",
                "提示 1：題目給了兩邊長 a、b 與夾角 C 的餘弦值 cosC，思考要使用哪一個三角形定理？",
                "提示 2：先用餘弦定理 c² = a² + b² - 2ab cosC 求出 c；再用 sin²C + cos²C = 1 求出 sinC，代入面積公式 (1/2)ab sinC。",
                "步驟 1：c² = 5² + 7² - 2(5)(7)(1/7) = 64 ⇒ c = 8。\n"
                + "步驟 2：sinC = √(1 - 1/49) = (4√3)/7。\n"
                + "步驟 3：Area = (1/2) × 5 × 7 × (4√3)/7 = 10√3。",
                "c = 8，面積 = 10√3");

        insertMathProblem(db, "空間向量",
                "已知空間中兩向量 u = (1, 2, -2) 與 v = (2, -1, 2)，求內積 u · v 及兩向量夾角 θ 的餘弦值 cosθ。",
                "提示 1：空間向量的內積定義為各分量乘積之和：u · v = x₁x₂ + y₁y₂ + z₁z₂。",
                "提示 2：分別計算長度 |u| 與 |v|，再代入 cosθ = (u · v) / (|u||v|)。",
                "步驟 1：u · v = 1×2 + 2×(-1) + (-2)×2 = -4。\n"
                + "步驟 2：|u| = √(1+4+4) = 3，|v| = √(4+1+4) = 3。\n"
                + "步驟 3：cosθ = -4 / (3×3) = -4/9。",
                "u · v = -4，cosθ = -4/9");

        insertMathProblem(db, "指數與對數",
                "若 log₂(x - 1) + log₂(x + 3) = 5，求實數 x 之值。",
                "提示 1：先檢查對數的真數限制條件（真數必須大於 0），再將同底對數相加合併為相乘。",
                "提示 2：x > 1；合併後得 (x - 1)(x + 3) = 2⁵ = 32。",
                "步驟 1：真數條件 x > 1。\n"
                + "步驟 2：x² + 2x - 35 = 0 ⇒ (x + 7)(x - 5) = 0。\n"
                + "步驟 3：因 x > 1，故 x = -7 不合，答 x = 5。",
                "x = 5");

        // 10 科隨堂測驗題庫
        insertQuiz(db, "國文", "高一",
                "韓愈〈師說〉中「師者，所以傳道、受業、解惑也」，句中「所以」的意思為何？",
                "因此、結果", "用來……的人／方法", "原本的原因", "所有的事物",
                "B", "古文中「所以」多指「用來……的工具、方法或原因」，此處指老師是用來傳道授業解惑的人。");
        insertQuiz(db, "英文", "高二",
                "Weather ______, our class will go on a field trip to Yangmingshan tomorrow.",
                "permits", "permitted", "permitting", "to permit",
                "C", "此為獨立分詞構句，Weather 與 permit 為主動關係，故用現在分詞 permitting。");
        insertQuiz(db, "數學", "高二",
                "在 △ABC 中，若 a = 3, b = 4, ∠C = 60°，則邊長 c 為何？",
                "√13", "√19", "5", "√37",
                "A", "由餘弦定理 c² = 3² + 4² - 2(3)(4)cos60° = 13，故 c = √13。");
        insertQuiz(db, "物理", "高三",
                "在光電效應實驗中，若入射光頻率已高於底限頻率，僅增強入射光強度（不改頻率），下列何者會增加？",
                "光電子的最大動能", "光電流大小（單位時間逸出電子數）", "金屬的功函數", "截止電壓",
                "B", "單一光子能量 E = hf 只與頻率有關；增強光強代表單位時間光子數增加，故光電流增加。");
        insertQuiz(db, "化學", "高二",
                "可逆反應達成平衡時，若加入適當的催化劑，對該反應有何影響？",
                "平衡常數 K 變大", "正反應速率變快，逆反應速率不變", "正逆反應速率同時加快，平衡不移動", "產物平衡濃度增加",
                "C", "催化劑同幅度降低正逆反應活化能，縮短達平衡時間，但不改變平衡位置與 K 值。");
        insertQuiz(db, "生物", "高一",
                "減數分裂過程中，同源染色體發生聯會與互換的時期為何？",
                "第一減數分裂前期", "第一減數分裂後期", "第二減數分裂前期", "有絲分裂中期",
                "A", "同源染色體聯會形成四分體並發生互換，是在減數分裂 I 前期。");
        insertQuiz(db, "地科", "高一",
                "下列哪一種板塊邊界最常出現「深源地震」與「安山岩質火山島弧」？",
                "張裂性板塊邊界", "聚合性板塊邊界", "錯動性板塊邊界", "中洋脊裂谷帶",
                "B", "聚合性板塊邊界因海洋板塊隱沒至軟流圈，沿班尼奧夫帶會產生淺、中、深源地震並伴隨火山弧。");
        insertQuiz(db, "歷史", "高一",
                "1921 年由林獻堂、蔣渭水等人成立，推動台灣近代文化啟蒙與非武裝抗日運動的核心組織為何？",
                "台灣民主國", "台灣文化協會", "新民會", "皇民奉公會",
                "B", "1921 年成立的台灣文化協會透過讀報社、演講會啟迪民智，是日治時期非武裝抗日核心。");
        insertQuiz(db, "地理", "高一",
                "若要找出「距離便利商店 300 公尺範圍內的所有住宅區」，最適合使用 GIS 的哪兩項空間分析功能？",
                "地形剖面與視域分析", "環域分析與疊圖分析", "最短路徑與地勢分析", "內插法與方位角分析",
                "B", "先用環域分析畫出 300 公尺範圍，再與住宅區圖層進行疊圖分析。");
        insertQuiz(db, "公民", "高二",
                "依我國現行《民法》規定，滿幾歲即為完全行為能力人，可獨立簽訂有效契約？",
                "16 歲", "18 歲", "20 歲", "22 歲",
                "B", "我國《民法》已修正將成年年齡下修為 18 歲，滿 18 歲即具完全行為能力。");
    }

    private void insertLesson(SQLiteDatabase db, String subject, String grade, String unit, String title, String content, String keyPoints) {
        ContentValues cv = new ContentValues();
        cv.put("subject", subject);
        cv.put("grade", grade);
        cv.put("unit", unit);
        cv.put("title", title);
        cv.put("content", content);
        cv.put("key_points", keyPoints);
        db.insertWithOnConflict("lessons", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void insertVocab(SQLiteDatabase db, String word, String pos, String phonetic, String meaningZh, String exEn, String exZh) {
        ContentValues cv = new ContentValues();
        cv.put("word", word.toLowerCase());
        cv.put("pos", pos);
        cv.put("phonetic", phonetic);
        cv.put("meaning_zh", meaningZh);
        cv.put("example_en", exEn);
        cv.put("example_zh", exZh);
        db.insertWithOnConflict("vocab", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void insertMathProblem(SQLiteDatabase db, String topic, String question, String hint1, String hint2, String solution, String answer) {
        ContentValues cv = new ContentValues();
        cv.put("topic", topic);
        cv.put("question", question);
        cv.put("hint1", hint1);
        cv.put("hint2", hint2);
        cv.put("solution", solution);
        cv.put("answer", answer);
        db.insertWithOnConflict("math_problems", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void insertQuiz(SQLiteDatabase db, String subject, String grade, String question, String a, String b, String c, String d, String correct, String exp) {
        ContentValues cv = new ContentValues();
        cv.put("subject", subject);
        cv.put("grade", grade);
        cv.put("question", question);
        cv.put("opt_a", a);
        cv.put("opt_b", b);
        cv.put("opt_c", c);
        cv.put("opt_d", d);
        cv.put("correct_opt", correct);
        cv.put("explanation", exp);
        db.insertWithOnConflict("quiz_questions", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    public List<MathProblem> getRelatedMathProblems(String title, String unit, int limit) {
        List<MathProblem> all = getAllMathProblems();
        if (all.isEmpty()) return all;
        List<String> keywords = new ArrayList<>();
        String raw = (unit == null ? "" : unit) + " " + (title == null ? "" : title);
        for (String tok : raw.split("[\\s、，。・：:（）()\\[\\]/\\-]+")) {
            String t = tok.trim();
            if (t.length() >= 2 && !"108課綱".equals(t) && !"第一冊".equals(t) && !"第二冊".equals(t)
                    && !"第三冊".equals(t) && !"第四冊".equals(t)) {
                keywords.add(t);
            }
        }
        java.util.Collections.sort(all, (a, b) -> {
            int sa = scoreMathRelevance(a, keywords);
            int sb = scoreMathRelevance(b, keywords);
            return Integer.compare(sb, sa);
        });
        List<MathProblem> out = new ArrayList<>();
        for (int i = 0; i < all.size() && i < limit; i++) {
            out.add(all.get(i));
        }
        return out;
    }

    private int scoreMathRelevance(MathProblem m, List<String> keywords) {
        int score = 0;
        String text = (m.topic == null ? "" : m.topic) + " " + (m.question == null ? "" : m.question);
        for (String kw : keywords) {
            if (text.contains(kw)) score += 5;
            else if (kw.length() >= 4) {
                for (int i = 0; i <= kw.length() - 2; i += 2) {
                    if (text.contains(kw.substring(i, i + 2))) {
                        score += 1;
                        break;
                    }
                }
            }
        }
        return score;
    }

    public List<Lesson> getLessonsBySubjectAndGrade(String subject, String grade) {
        List<Lesson> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        boolean allGrades = (grade == null || "全部".equals(grade));
        String sql = allGrades
                ? "SELECT id, subject, grade, unit, title, content, key_points FROM lessons WHERE subject = ? ORDER BY grade ASC, id ASC"
                : "SELECT id, subject, grade, unit, title, content, key_points FROM lessons WHERE subject = ? AND grade = ? ORDER BY id ASC";
        String[] args = allGrades ? new String[]{subject} : new String[]{subject, grade};
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                Lesson l = new Lesson();
                l.id = c.getLong(0);
                l.subject = c.getString(1);
                l.grade = c.getString(2);
                l.unit = c.getString(3);
                l.title = c.getString(4);
                l.content = c.getString(5);
                l.keyPoints = c.getString(6);
                list.add(l);
            }
        }
        return list;
    }

    public List<VocabEntry> searchVocab(String query) {
        List<VocabEntry> list = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) {
            return list;
        }
        String q = "%" + query.trim().toLowerCase() + "%";
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT word, pos, phonetic, meaning_zh, example_en, example_zh FROM vocab "
                        + "WHERE LOWER(word) LIKE ? OR meaning_zh LIKE ? ORDER BY word ASC LIMIT 20",
                new String[]{q, q})) {
            while (c.moveToNext()) {
                VocabEntry v = new VocabEntry();
                v.word = c.getString(0);
                v.pos = c.getString(1);
                v.phonetic = c.getString(2);
                v.meaningZh = c.getString(3);
                v.exampleEn = c.getString(4);
                v.exampleZh = c.getString(5);
                list.add(v);
            }
        }
        return list;
    }

    public List<MathProblem> getAllMathProblems() {
        List<MathProblem> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, topic, question, hint1, hint2, solution, answer FROM math_problems ORDER BY id ASC",
                null)) {
            while (c.moveToNext()) {
                MathProblem m = new MathProblem();
                m.id = c.getLong(0);
                m.topic = c.getString(1);
                m.question = c.getString(2);
                m.hint1 = c.getString(3);
                m.hint2 = c.getString(4);
                m.solution = c.getString(5);
                m.answer = c.getString(6);
                list.add(m);
            }
        }
        return list;
    }

    public QuizQuestion generateRandomVocabQuiz() {
        List<VocabEntry> picks = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT word, pos, meaning_zh FROM vocab WHERE meaning_zh != '' ORDER BY RANDOM() LIMIT 4",
                null)) {
            while (c.moveToNext()) {
                VocabEntry v = new VocabEntry();
                v.word = c.getString(0);
                v.pos = c.getString(1);
                v.meaningZh = c.getString(2);
                picks.add(v);
            }
        }
        if (picks.size() < 4) return null;
        VocabEntry target = picks.get(0);
        java.util.Collections.shuffle(picks);
        String[] labels = {"A", "B", "C", "D"};
        QuizQuestion q = new QuizQuestion();
        q.subject = "英文";
        q.grade = "7000單字";
        q.question = "【7000 單字隨堂測驗】請問「" + target.word + "」(" + target.pos + ") 的中文釋義為何？";
        q.optA = picks.get(0).meaningZh;
        q.optB = picks.get(1).meaningZh;
        q.optC = picks.get(2).meaningZh;
        q.optD = picks.get(3).meaningZh;
        for (int i = 0; i < 4; i++) {
            if (picks.get(i).word.equals(target.word)) {
                q.correctOpt = labels[i];
                break;
            }
        }
        q.explanation = target.word + " (" + target.pos + ") ：" + target.meaningZh;
        return q;
    }

    public void recordStudyActivity(String subject, String activityType, String detail, int durationSec, int isCorrect) {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.TAIWAN)
                .format(new java.util.Date());
        ContentValues cv = new ContentValues();
        cv.put("log_date", today);
        cv.put("subject", subject == null ? "綜合" : subject);
        cv.put("activity_type", activityType == null ? "學習" : activityType);
        cv.put("detail", detail == null ? "" : detail);
        cv.put("duration_sec", Math.max(0, durationSec));
        cv.put("is_correct", isCorrect);
        cv.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("study_logs", null, cv);
    }

    public String buildProgressReportText() {
        SQLiteDatabase db = getReadableDatabase();
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.TAIWAN)
                .format(new java.util.Date());
        StringBuilder sb = new StringBuilder();

        // 1. 今日與累計時間
        int todaySec = 0;
        int totalSec = 0;
        try (Cursor c = db.rawQuery(
                "SELECT COALESCE(SUM(CASE WHEN log_date = ? THEN duration_sec ELSE 0 END), 0), "
                        + "COALESCE(SUM(duration_sec), 0) FROM study_logs",
                new String[]{today})) {
            if (c.moveToFirst()) {
                todaySec = c.getInt(0);
                totalSec = c.getInt(1);
            }
        }
        sb.append("📅 今日日期：").append(today).append("\n")
                .append("⏱️ 今日學習時間：").append(todaySec / 60).append(" 分 ").append(todaySec % 60).append(" 秒\n")
                .append("📚 累計總學習時間：").append(totalSec / 60).append(" 分鐘\n\n");

        // 2. 各科學習與測驗答對率統計
        sb.append("【各科學習與測驗統計】\n");
        try (Cursor c = db.rawQuery(
                "SELECT subject, "
                        + "SUM(CASE WHEN activity_type = '閱讀教材' THEN 1 ELSE 0 END) AS reads, "
                        + "SUM(CASE WHEN activity_type = '隨堂測驗' THEN 1 ELSE 0 END) AS quizzes, "
                        + "SUM(CASE WHEN activity_type = '隨堂測驗' AND is_correct = 1 THEN 1 ELSE 0 END) AS right_cnt "
                        + "FROM study_logs GROUP BY subject ORDER BY (reads + quizzes) DESC",
                null)) {
            boolean hasAny = false;
            while (c.moveToNext()) {
                hasAny = true;
                String subj = c.getString(0);
                int reads = c.getInt(1);
                int quizzes = c.getInt(2);
                int right = c.getInt(3);
                sb.append("• ").append(subj).append("：閱讀 ").append(reads).append(" 次");
                if (quizzes > 0) {
                    int pct = Math.round((right * 100f) / quizzes);
                    sb.append("｜測驗 ").append(right).append("/").append(quizzes).append(" 題 (").append(pct).append("%)");
                }
                sb.append("\n");
            }
            if (!hasAny) {
                sb.append("（目前尚無學習紀錄）\n");
            }
        }

        // 3. 最近 15 筆活動紀錄
        sb.append("\n【最近 15 筆學習明細】\n");
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MM/dd HH:mm", java.util.Locale.TAIWAN);
        try (Cursor c = db.rawQuery(
                "SELECT created_at, subject, activity_type, detail, is_correct FROM study_logs "
                        + "ORDER BY id DESC LIMIT 15",
                null)) {
            while (c.moveToNext()) {
                String t = fmt.format(new java.util.Date(c.getLong(0)));
                String subj = c.getString(1);
                String type = c.getString(2);
                String detail = c.getString(3);
                int correct = c.getInt(4);
                String mark = (correct == 1) ? " ✅" : (correct == 0 ? " ❌" : "");
                if (detail.length() > 26) detail = detail.substring(0, 26) + "...";
                sb.append(t).append(" [").append(subj).append("] ").append(type)
                        .append(" - ").append(detail).append(mark).append("\n");
            }
        }
        return sb.toString().trim();
    }

    public void clearStudyLogs() {
        getWritableDatabase().delete("study_logs", null, null);
    }

    /**
     * 依課程主題與年級抽取最相關且未重複作答的測驗題（供本課通關測驗與錯題補考使用）。
     */
    public List<QuizQuestion> getRelatedQuizzesForLesson(String subject, String grade, String title,
                                                         String unit, java.util.Set<Long> excludeIds, int limit) {
        List<QuizQuestion> sameGrade = getQuizBySubjectAndGrade(subject, grade);
        List<QuizQuestion> allGrade = getQuizBySubjectAndGrade(subject, "全部");
        List<QuizQuestion> pool = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (QuizQuestion q : sameGrade) {
            if (excludeIds == null || !excludeIds.contains(q.id)) {
                pool.add(q);
                seen.add(q.id);
            }
        }
        for (QuizQuestion q : allGrade) {
            if (!seen.contains(q.id) && (excludeIds == null || !excludeIds.contains(q.id))) {
                pool.add(q);
            }
        }
        if (pool.isEmpty() && !allGrade.isEmpty()) {
            pool.addAll(allGrade); // 若全部題目皆已練習過，允許重新抽取
        }
        // 萃取課名與單元中的 2 字以上關鍵字進行相關性排序
        List<String> keywords = new ArrayList<>();
        String raw = (unit == null ? "" : unit) + " " + (title == null ? "" : title);
        for (String tok : raw.split("[\\s、，。・：:（）()\\[\\]/\\-]+")) {
            String t = tok.trim();
            if (t.length() >= 2 && !"108課綱".equals(t) && !"學測衝刺".equals(t)) {
                keywords.add(t);
            }
        }
        java.util.Collections.shuffle(pool);
        java.util.Collections.sort(pool, (a, b) -> {
            int sa = scoreRelevance(a, grade, keywords);
            int sb = scoreRelevance(b, grade, keywords);
            return Integer.compare(sb, sa);
        });
        List<QuizQuestion> out = new ArrayList<>();
        for (int i = 0; i < pool.size() && i < limit; i++) {
            out.add(pool.get(i));
        }
        return out;
    }

    private int scoreRelevance(QuizQuestion q, String targetGrade, List<String> keywords) {
        int score = (targetGrade != null && targetGrade.equals(q.grade)) ? 2 : 0;
        String text = (q.question == null ? "" : q.question) + " " + (q.explanation == null ? "" : q.explanation);
        for (String kw : keywords) {
            if (text.contains(kw)) score += 5;
            else if (kw.length() >= 4) {
                for (int i = 0; i <= kw.length() - 2; i += 2) {
                    if (text.contains(kw.substring(i, i + 2))) {
                        score += 1;
                        break;
                    }
                }
            }
        }
        return score;
    }

    /**
     * 取得歷屆學測／分科／模擬實戰試題。
     */
    public List<QuizQuestion> getExamQuizBySubject(String subject) {
        List<QuizQuestion> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT id, subject, grade, question, opt_a, opt_b, opt_c, opt_d, correct_opt, explanation "
                + "FROM quiz_questions WHERE subject = ? AND (question LIKE '%學測%' OR question LIKE '%分科%' OR grade = '高三') "
                + "ORDER BY id ASC";
        try (Cursor c = db.rawQuery(sql, new String[]{subject})) {
            while (c.moveToNext()) {
                QuizQuestion q = new QuizQuestion();
                q.id = c.getLong(0);
                q.subject = c.getString(1);
                q.grade = c.getString(2);
                q.question = c.getString(3);
                q.optA = c.getString(4);
                q.optB = c.getString(5);
                q.optC = c.getString(6);
                q.optD = c.getString(7);
                q.correctOpt = c.getString(8);
                q.explanation = c.getString(9);
                list.add(q);
            }
        }
        return list;
    }

    private void createLessonProgressTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS lesson_progress ("
                + "lesson_key TEXT PRIMARY KEY,"
                + "subject TEXT NOT NULL,"
                + "grade TEXT NOT NULL,"
                + "status INTEGER NOT NULL DEFAULT 0,"
                + "best_score INTEGER NOT NULL DEFAULT 0,"
                + "attempts INTEGER NOT NULL DEFAULT 0,"
                + "updated_at TEXT NOT NULL)");
    }

    private String nowTimeStr() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.TAIWAN).format(new java.util.Date());
    }

    public void markLessonRead(String subject, String grade, String title) {
        if (subject == null || title == null) return;
        SQLiteDatabase db = getWritableDatabase();
        createLessonProgressTable(db);
        String key = subject + "|" + title;
        String now = nowTimeStr();
        int curStatus = 0;
        try (Cursor c = db.rawQuery("SELECT status FROM lesson_progress WHERE lesson_key = ?", new String[]{key})) {
            if (c.moveToFirst()) curStatus = c.getInt(0);
        }
        if (curStatus < 1) {
            db.execSQL("INSERT OR REPLACE INTO lesson_progress (lesson_key, subject, grade, status, best_score, attempts, updated_at) "
                    + "VALUES (?, ?, ?, 1, 0, 0, ?)", new Object[]{key, subject, grade == null ? "高一" : grade, now});
        }
    }

    /**
     * 標記課程測驗通關；回傳 true 代表「首次通關」，可發放首次通關積分。
     */
    public boolean markLessonPassed(String subject, String grade, String title, int score, int total) {
        if (subject == null || title == null) return false;
        SQLiteDatabase db = getWritableDatabase();
        createLessonProgressTable(db);
        String key = subject + "|" + title;
        String now = nowTimeStr();
        int curStatus = 0;
        int best = 0;
        int attempts = 0;
        try (Cursor c = db.rawQuery("SELECT status, best_score, attempts FROM lesson_progress WHERE lesson_key = ?", new String[]{key})) {
            if (c.moveToFirst()) {
                curStatus = c.getInt(0);
                best = c.getInt(1);
                attempts = c.getInt(2);
            }
        }
        boolean firstPass = (curStatus < 2);
        int pct = total > 0 ? (score * 100 / total) : 100;
        db.execSQL("INSERT OR REPLACE INTO lesson_progress (lesson_key, subject, grade, status, best_score, attempts, updated_at) "
                + "VALUES (?, ?, ?, 2, ?, ?, ?)",
                new Object[]{key, subject, grade == null ? "高一" : grade, Math.max(best, pct), attempts + 1, now});
        return firstPass;
    }

    public void recordLessonQuizAttempt(String subject, String grade, String title, int score, int total) {
        if (subject == null || title == null) return;
        SQLiteDatabase db = getWritableDatabase();
        createLessonProgressTable(db);
        String key = subject + "|" + title;
        String now = nowTimeStr();
        int curStatus = 1;
        int best = 0;
        int attempts = 0;
        try (Cursor c = db.rawQuery("SELECT status, best_score, attempts FROM lesson_progress WHERE lesson_key = ?", new String[]{key})) {
            if (c.moveToFirst()) {
                curStatus = Math.max(1, c.getInt(0));
                best = c.getInt(1);
                attempts = c.getInt(2);
            }
        }
        int pct = total > 0 ? (score * 100 / total) : 0;
        db.execSQL("INSERT OR REPLACE INTO lesson_progress (lesson_key, subject, grade, status, best_score, attempts, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                new Object[]{key, subject, grade == null ? "高一" : grade, curStatus, Math.max(best, pct), attempts + 1, now});
    }

    public java.util.Map<String, Integer> getLessonStatusMap(String subject) {
        java.util.Map<String, Integer> map = new java.util.HashMap<>();
        SQLiteDatabase db = getReadableDatabase();
        createLessonProgressTable(db);
        try (Cursor c = db.rawQuery("SELECT lesson_key, status FROM lesson_progress WHERE subject = ?", new String[]{subject})) {
            while (c.moveToNext()) {
                map.put(c.getString(0), c.getInt(1));
            }
        }
        return map;
    }

    /**
     * 依英文課文內容與年級，從單字庫抽出本課相關必學單字（含音標、詞性、雙語例句）。
     */
    public List<VocabEntry> getVocabForLesson(String grade, String content, String keyPoints, int limit) {
        List<VocabEntry> result = new ArrayList<>();
        java.util.Set<String> seenWords = new java.util.HashSet<>();
        SQLiteDatabase db = getReadableDatabase();

        String rawText = ((content == null ? "" : content) + " " + (keyPoints == null ? "" : keyPoints)).toLowerCase(java.util.Locale.ROOT);
        java.util.Set<String> tokens = new java.util.LinkedHashSet<>();
        for (String tok : rawText.split("[^a-z]+")) {
            if (tok.length() >= 4 && !"that".equals(tok) && !"this".equals(tok) && !"with".equals(tok)
                    && !"from".equals(tok) && !"have".equals(tok) && !"will".equals(tok) && !"what".equals(tok)
                    && !"when".equals(tok) && !"which".equals(tok) && !"were".equals(tok) && !"been".equals(tok)
                    && !"example".equals(tok) && !"level".equals(tok) && !"ceec".equals(tok)) {
                tokens.add(tok);
            }
        }

        // 1. 優先匹配課文中實際出現的單字
        if (!tokens.isEmpty()) {
            List<String> tokenList = new ArrayList<>(tokens);
            int maxCheck = Math.min(tokenList.size(), 40);
            StringBuilder placeholders = new StringBuilder();
            String[] args = new String[maxCheck];
            for (int i = 0; i < maxCheck; i++) {
                if (i > 0) placeholders.append(",");
                placeholders.append("?");
                args[i] = tokenList.get(i);
            }
            String sql = "SELECT word, pos, phonetic, meaning_zh, example_en, example_zh FROM vocab "
                    + "WHERE LOWER(word) IN (" + placeholders + ") AND example_en != '' LIMIT " + limit;
            try (Cursor c = db.rawQuery(sql, args)) {
                while (c.moveToNext()) {
                    VocabEntry v = readVocabCursor(c);
                    if (seenWords.add(v.word.toLowerCase(java.util.Locale.ROOT))) {
                        result.add(v);
                    }
                }
            }
        }

        // 2. 不足 limit 時，依年級 CEEC Level 補齊精選例句單字（同一課維持穩定順序）
        if (result.size() < limit) {
            String lvFilter = "高三".equals(grade)
                    ? "(meaning_zh LIKE '%Lv.4%' OR meaning_zh LIKE '%Lv.5%' OR meaning_zh LIKE '%Lv.6%')"
                    : ("高二".equals(grade)
                    ? "(meaning_zh LIKE '%Lv.3%' OR meaning_zh LIKE '%Lv.4%')"
                    : "(meaning_zh LIKE '%Lv.1%' OR meaning_zh LIKE '%Lv.2%' OR meaning_zh LIKE '%Lv.3%')");
            int offset = Math.abs(rawText.hashCode()) % 120;
            String sql = "SELECT word, pos, phonetic, meaning_zh, example_en, example_zh FROM vocab "
                    + "WHERE " + lvFilter + " AND example_en != '' AND example_zh != '' LIMIT ? OFFSET ?";
            try (Cursor c = db.rawQuery(sql, new String[]{String.valueOf(limit * 2), String.valueOf(offset)})) {
                while (c.moveToNext() && result.size() < limit) {
                    VocabEntry v = readVocabCursor(c);
                    if (seenWords.add(v.word.toLowerCase(java.util.Locale.ROOT))) {
                        result.add(v);
                    }
                }
            }
        }
        return result;
    }

    private VocabEntry readVocabCursor(Cursor c) {
        VocabEntry v = new VocabEntry();
        v.word = c.getString(0);
        v.pos = c.getString(1);
        v.phonetic = c.getString(2);
        v.meaningZh = c.getString(3);
        v.exampleEn = c.getString(4);
        v.exampleZh = c.getString(5);
        return v;
    }

    /**
     * 依本課單字與例句動態生成一題實戰填空測驗題，確保學過即測驗。
     */
    public QuizQuestion buildVocabQuizFromEntry(VocabEntry target, String grade) {
        if (target == null) return null;
        SQLiteDatabase db = getReadableDatabase();
        List<VocabEntry> distractors = new ArrayList<>();
        try (Cursor c = db.rawQuery(
                "SELECT word, pos, phonetic, meaning_zh, example_en, example_zh FROM vocab "
                        + "WHERE word != ? ORDER BY RANDOM() LIMIT 3", new String[]{target.word})) {
            while (c.moveToNext()) {
                distractors.add(readVocabCursor(c));
            }
        }
        if (distractors.size() < 3) return null;

        List<String> choices = new ArrayList<>();
        choices.add(target.word + "（" + target.meaningZh + "）");
        for (VocabEntry d : distractors) {
            choices.add(d.word + "（" + d.meaningZh + "）");
        }
        String correctText = choices.get(0);
        java.util.Collections.shuffle(choices);
        String[] labels = {"A", "B", "C", "D"};
        String correctLabel = "A";
        for (int i = 0; i < 4; i++) {
            if (choices.get(i).equals(correctText)) {
                correctLabel = labels[i];
                break;
            }
        }

        String masked = target.exampleEn.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(target.word) + "[a-z]*\\b", "______");
        if (masked.equals(target.exampleEn)) {
            masked = "「" + target.meaningZh + "」最適合對應下列哪一個本課單字？\n例句參考：" + target.exampleEn;
        } else {
            masked = "【本課單字實戰填空】請依句意選出最適合填入空格的單字：\n" + masked + "\n（中文語意：" + target.exampleZh + "）";
        }

        QuizQuestion q = new QuizQuestion();
        q.id = -Math.abs((long) target.word.hashCode()) - 1L;
        q.subject = "英文";
        q.grade = grade == null ? "高一" : grade;
        q.question = masked;
        q.optA = choices.get(0);
        q.optB = choices.get(1);
        q.optC = choices.get(2);
        q.optD = choices.get(3);
        q.correctOpt = correctLabel;
        q.explanation = target.word + " " + target.phonetic + " (" + target.pos + ") " + target.meaningZh
                + "\n完整例句：" + target.exampleEn + "\n翻譯：" + target.exampleZh;
        return q;
    }

    public List<QuizQuestion> getQuizBySubjectAndGrade(String subject, String grade) {
        List<QuizQuestion> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        boolean allGrades = (grade == null || "全部".equals(grade));
        String sql = allGrades
                ? "SELECT id, subject, grade, question, opt_a, opt_b, opt_c, opt_d, correct_opt, explanation FROM quiz_questions WHERE subject = ? ORDER BY grade ASC, id ASC"
                : "SELECT id, subject, grade, question, opt_a, opt_b, opt_c, opt_d, correct_opt, explanation FROM quiz_questions WHERE subject = ? AND grade = ? ORDER BY id ASC";
        String[] args = allGrades ? new String[]{subject} : new String[]{subject, grade};
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                QuizQuestion q = new QuizQuestion();
                q.id = c.getLong(0);
                q.subject = c.getString(1);
                q.grade = c.getString(2);
                q.question = c.getString(3);
                q.optA = c.getString(4);
                q.optB = c.getString(5);
                q.optC = c.getString(6);
                q.optD = c.getString(7);
                q.correctOpt = c.getString(8);
                q.explanation = c.getString(9);
                list.add(q);
            }
        }
        return list;
    }

    /**
     * 將雲端白名單同步下來的教材/單字/題庫寫入本地資料庫（交易保護 + upsert）。
     */
    public int syncFromCloudJson(JSONObject root) {
        SQLiteDatabase db = getWritableDatabase();
        return upsertFromJson(db, root, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private int upsertFromJson(SQLiteDatabase db, JSONObject root, int conflictMode) {
        int count = 0;
        db.beginTransaction();
        try {
            JSONArray lessonsArr = root.optJSONArray("lessons");
            if (lessonsArr != null) {
                for (int i = 0; i < lessonsArr.length(); i++) {
                    JSONObject o = lessonsArr.getJSONObject(i);
                    String subject = o.optString("subject", "").trim();
                    String title = o.optString("title", "").trim();
                    if (subject.isEmpty() || title.isEmpty()) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("subject", subject);
                    cv.put("grade", o.optString("grade", "高一"));
                    cv.put("unit", o.optString("unit", "補充教材"));
                    cv.put("title", title);
                    cv.put("content", o.optString("content", ""));
                    cv.put("key_points", o.optString("key_points", ""));
                    db.insertWithOnConflict("lessons", null, cv, conflictMode);
                    count++;
                }
            }
            JSONArray vocabArr = root.optJSONArray("vocab");
            if (vocabArr != null) {
                for (int i = 0; i < vocabArr.length(); i++) {
                    JSONObject o = vocabArr.getJSONObject(i);
                    String word = o.optString("word", "").trim().toLowerCase();
                    if (word.isEmpty()) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("word", word);
                    cv.put("pos", o.optString("pos", ""));
                    cv.put("phonetic", o.optString("phonetic", ""));
                    cv.put("meaning_zh", o.optString("meaning_zh", ""));
                    cv.put("example_en", o.optString("example_en", ""));
                    cv.put("example_zh", o.optString("example_zh", ""));
                    db.insertWithOnConflict("vocab", null, cv, conflictMode);
                    count++;
                }
            }
            JSONArray mathArr = root.optJSONArray("math_problems");
            if (mathArr != null) {
                for (int i = 0; i < mathArr.length(); i++) {
                    JSONObject o = mathArr.getJSONObject(i);
                    String question = o.optString("question", "").trim();
                    if (question.isEmpty()) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("topic", o.optString("topic", "綜合練習"));
                    cv.put("question", question);
                    cv.put("hint1", o.optString("hint1", ""));
                    cv.put("hint2", o.optString("hint2", ""));
                    cv.put("solution", o.optString("solution", ""));
                    cv.put("answer", o.optString("answer", ""));
                    db.insertWithOnConflict("math_problems", null, cv, conflictMode);
                    count++;
                }
            }
            JSONArray quizArr = root.optJSONArray("quiz_questions");
            if (quizArr != null) {
                for (int i = 0; i < quizArr.length(); i++) {
                    JSONObject o = quizArr.getJSONObject(i);
                    String question = o.optString("question", "").trim();
                    if (question.isEmpty()) continue;
                    ContentValues cv = new ContentValues();
                    cv.put("subject", o.optString("subject", "綜合"));
                    cv.put("grade", o.optString("grade", "高一"));
                    cv.put("question", question);
                    cv.put("opt_a", o.optString("opt_a", ""));
                    cv.put("opt_b", o.optString("opt_b", ""));
                    cv.put("opt_c", o.optString("opt_c", ""));
                    cv.put("opt_d", o.optString("opt_d", ""));
                    cv.put("correct_opt", o.optString("correct_opt", "A"));
                    cv.put("explanation", o.optString("explanation", ""));
                    db.insertWithOnConflict("quiz_questions", null, cv, conflictMode);
                    count++;
                }
            }
            db.setTransactionSuccessful();
        } catch (Exception e) {
            // 交易未設為成功會自動 rollback
        } finally {
            db.endTransaction();
        }
        return count;
    }

    // ==================== 遊戲化獎勵、卡冊與兌換商店 ====================

    public static class GamifyStatus {
        public int xp;
        public int spendableXp;
        public int level;
        public String rankTitle;
        public int xpInLevel;
        public int xpForNextLevel;
        public int streakDays;
        public int freezeCards;
        public int dailyTasksDone;
        public int cardsCount;
    }

    public static class AwardResult {
        public int gainedXp;
        public boolean leveledUp;
        public int newLevel;
        public boolean dailyBonusTriggered;
        public CardItem drawnCard;
    }

    public static class CardItem {
        public String cardId;
        public String title;
        public String subject;
        public String rarity;
        public String flavorText;
        public boolean owned;
    }

    public static class RewardItem {
        public long id;
        public String title;
        public int costXp;
        public int redeemedCount;
    }

    public static class VoucherItem {
        public long id;
        public String rewardTitle;
        public int costXp;
        public String status;
        public long createdAt;
    }

    private static final String[][] CARD_POOL = {
            {"C01", "先天下之憂而憂", "國文", "R", "范仲淹〈岳陽樓記〉：士人以天下為己任的胸懷。"},
            {"C02", "賦比興三法", "國文", "N", "《詩經》三大表現手法：直陳其事、比喻、起興。"},
            {"C03", "知人論世", "國文", "SR", "結合作者生平與時代背景讀古文，方能見微知著。"},
            {"C04", "7000 單字破曉", "英文", "N", "每日記憶 10 個高頻單字搭配例句，語感自然成形。"},
            {"C05", "假設語氣與倒裝", "英文", "R", "Never have I seen... 否定副詞置首助動詞提前。"},
            {"C06", "學測閱讀神盾", "英文", "SSR", "掌握轉折詞與段落主旨，長篇閱讀也能迎刃而解。"},
            {"C07", "三角函數正餘弦", "數學", "N", "sin²θ + cos²θ = 1，所有恆等式的起點。"},
            {"C08", "貝氏定理之眼", "數學", "SR", "依新證據更新條件機率，看穿假陽性陷阱。"},
            {"C09", "微積分基本定理", "數學", "SSR", "微分求瞬時變化率，積分累積面積，兩者互為逆運算。"},
            {"C10", "牛頓三大運動定律", "物理", "N", "慣性、F=ma、作用力與反作用力，力學基石。"},
            {"C11", "都卜勒效應波紋", "物理", "R", "波源接近時波前壓縮、頻率升高，遠離則降低。"},
            {"C12", "量子能階躍遷", "物理", "SSR", "電子在不同能階間躍遷，ΔE = hf 決定光譜線。"},
            {"C13", "化學計量莫耳橋", "化學", "N", "質量 ÷ 莫耳質量 = 莫耳數，連結微觀與巨觀。"},
            {"C14", "勒沙特列原理", "化學", "SR", "平衡系統受擾動時，會向抵消改變的方向移動。"},
            {"C15", "細胞能量工廠", "生物", "N", "粒線體電子傳遞鏈產生有氧呼吸最多的 ATP。"},
            {"C16", "PCR 三步驟循環", "生物", "SR", "變性、黏合、延伸，讓 DNA 片段呈指數倍放大。"},
            {"C17", "板塊構造與縫合帶", "地科", "R", "台灣花東縱谷是歐亞板塊與菲律賓海板塊的碰撞縫合帶。"},
            {"C18", "大航海全球交換", "歷史", "R", "15 世紀末新航路串連全球貿易，改變作物與世界格局。"},
            {"C19", "比較利益法則", "公民", "SR", "各國專注生產機會成本較低之產品，貿易可創造雙贏。"},
            {"C20", "全科制霸徽章", "綜合", "SSR", "文理兼修、持之以恆，成就屬於自己的高中知識殿堂！"}
    };

    private void createGamifyTablesAndSeed(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS gamify_state ("
                + "id INTEGER PRIMARY KEY CHECK(id=1),"
                + "xp INTEGER NOT NULL DEFAULT 0,"
                + "spendable_xp INTEGER NOT NULL DEFAULT 0,"
                + "streak_days INTEGER NOT NULL DEFAULT 0,"
                + "freeze_cards INTEGER NOT NULL DEFAULT 1,"
                + "last_active_date TEXT NOT NULL DEFAULT '',"
                + "daily_tasks_done INTEGER NOT NULL DEFAULT 0,"
                + "daily_date TEXT NOT NULL DEFAULT '')");

        db.execSQL("CREATE TABLE IF NOT EXISTS collected_cards ("
                + "card_id TEXT PRIMARY KEY,"
                + "title TEXT NOT NULL,"
                + "subject TEXT NOT NULL,"
                + "rarity TEXT NOT NULL,"
                + "flavor_text TEXT NOT NULL,"
                + "obtained_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS reward_items ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "title TEXT NOT NULL UNIQUE,"
                + "cost_xp INTEGER NOT NULL,"
                + "redeemed_count INTEGER NOT NULL DEFAULT 0)");

        db.execSQL("CREATE TABLE IF NOT EXISTS reward_vouchers ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "reward_title TEXT NOT NULL,"
                + "cost_xp INTEGER NOT NULL,"
                + "status TEXT NOT NULL DEFAULT 'pending',"
                + "created_at INTEGER NOT NULL)");

        db.execSQL("INSERT OR IGNORE INTO gamify_state (id, xp, spendable_xp, streak_days, freeze_cards) VALUES (1, 0, 0, 0, 1)");

        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM reward_items", null)) {
            if (c.moveToFirst() && c.getInt(0) == 0) {
                String[][] defaults = {
                        {"🥤 飲料 / 珍珠奶茶一杯", "150"},
                        {"🎮 自由休息時間 30 分鐘", "250"},
                        {"🎬 看一場電影或動畫", "500"},
                        {"🎁 自選學習小物或課外書", "800"}
                };
                for (String[] r : defaults) {
                    ContentValues cv = new ContentValues();
                    cv.put("title", r[0]);
                    cv.put("cost_xp", Integer.parseInt(r[1]));
                    db.insertWithOnConflict("reward_items", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                }
            }
        }
    }

    /**
     * 管理員重設學生積分與遊戲化狀態；若 resetLessonProgress 為 true，一併清除課程通關與學習紀錄。
     */
    public void resetGamificationAndProgress(boolean resetLessonProgress) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            createGamifyTablesAndSeed(db);
            db.execSQL("UPDATE gamify_state SET xp=0, spendable_xp=0, streak_days=0, freeze_cards=1, last_active_date='', daily_tasks_done=0, daily_date='' WHERE id=1");
            db.execSQL("DELETE FROM collected_cards");
            db.execSQL("DELETE FROM reward_vouchers");
            if (resetLessonProgress) {
                createLessonProgressTable(db);
                db.execSQL("DELETE FROM lesson_progress");
                db.execSQL("DELETE FROM study_logs");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private String todayStr() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.TAIWAN)
                .format(new java.util.Date());
    }

    private String yesterdayStr() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.add(java.util.Calendar.DATE, -1);
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.TAIWAN)
                .format(cal.getTime());
    }

    private String twoDaysAgoStr() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.add(java.util.Calendar.DATE, -2);
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.TAIWAN)
                .format(cal.getTime());
    }

    private static String rankForLevel(int level) {
        if (level >= 15) return "大考戰神";
        if (level >= 10) return "學科宗師";
        if (level >= 6) return "高階達人";
        if (level >= 3) return "知識探索者";
        return "見習學子";
    }

    public GamifyStatus getGamifyStatus() {
        SQLiteDatabase db = getReadableDatabase();
        GamifyStatus st = new GamifyStatus();
        String today = todayStr();
        try (Cursor c = db.rawQuery(
                "SELECT xp, spendable_xp, streak_days, freeze_cards, daily_tasks_done, daily_date FROM gamify_state WHERE id=1",
                null)) {
            if (c.moveToFirst()) {
                st.xp = c.getInt(0);
                st.spendableXp = c.getInt(1);
                st.streakDays = c.getInt(2);
                st.freezeCards = c.getInt(3);
                st.dailyTasksDone = today.equals(c.getString(5)) ? c.getInt(4) : 0;
            }
        }
        st.level = 1 + (st.xp / 100);
        st.rankTitle = rankForLevel(st.level);
        st.xpInLevel = st.xp % 100;
        st.xpForNextLevel = 100;
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM collected_cards", null)) {
            if (c.moveToFirst()) st.cardsCount = c.getInt(0);
        }
        return st;
    }

    public AwardResult awardXp(int amount, boolean countsTowardDaily) {
        AwardResult out = new AwardResult();
        if (amount <= 0) return out;
        SQLiteDatabase db = getWritableDatabase();
        String today = todayStr();
        String yesterday = yesterdayStr();
        String twoDaysAgo = twoDaysAgoStr();

        int oldXp = 0, spendable = 0, streak = 0, freeze = 1, dailyDone = 0;
        String lastDate = "", dailyDate = "";
        try (Cursor c = db.rawQuery(
                "SELECT xp, spendable_xp, streak_days, freeze_cards, last_active_date, daily_tasks_done, daily_date FROM gamify_state WHERE id=1",
                null)) {
            if (c.moveToFirst()) {
                oldXp = c.getInt(0);
                spendable = c.getInt(1);
                streak = c.getInt(2);
                freeze = c.getInt(3);
                lastDate = c.getString(4);
                dailyDone = c.getInt(5);
                dailyDate = c.getString(6);
            }
        }

        if (!today.equals(dailyDate)) {
            dailyDone = 0;
        }
        if (countsTowardDaily) {
            dailyDone++;
            if (dailyDone == 5) {
                out.dailyBonusTriggered = true;
                amount += 30;
                if (freeze < 5) freeze++;
            }
        }

        if (!today.equals(lastDate)) {
            if (yesterday.equals(lastDate)) {
                streak = Math.max(1, streak + 1);
            } else if (twoDaysAgo.equals(lastDate) && freeze > 0) {
                freeze--;
                streak = Math.max(1, streak + 1);
            } else {
                streak = 1;
            }
            lastDate = today;
        }

        int oldLevel = 1 + (oldXp / 100);
        int newXp = oldXp + amount;
        int newLevel = 1 + (newXp / 100);
        spendable += amount;

        ContentValues cv = new ContentValues();
        cv.put("xp", newXp);
        cv.put("spendable_xp", spendable);
        cv.put("streak_days", streak);
        cv.put("freeze_cards", freeze);
        cv.put("last_active_date", lastDate);
        cv.put("daily_tasks_done", dailyDone);
        cv.put("daily_date", today);
        db.update("gamify_state", cv, "id=1", null);

        out.gainedXp = amount;
        out.newLevel = newLevel;
        if (newLevel > oldLevel) {
            out.leveledUp = true;
            out.drawnCard = drawAndSaveCard(db);
        }
        return out;
    }

    public CardItem drawCardWithPoints(int costXp) {
        SQLiteDatabase db = getWritableDatabase();
        int spendable = 0;
        try (Cursor c = db.rawQuery("SELECT spendable_xp FROM gamify_state WHERE id=1", null)) {
            if (c.moveToFirst()) spendable = c.getInt(0);
        }
        if (spendable < costXp) return null;
        ContentValues cv = new ContentValues();
        cv.put("spendable_xp", spendable - costXp);
        db.update("gamify_state", cv, "id=1", null);
        return drawAndSaveCard(db);
    }

    private CardItem drawAndSaveCard(SQLiteDatabase db) {
        java.util.List<String[]> unowned = new java.util.ArrayList<>();
        java.util.Set<String> ownedIds = new java.util.HashSet<>();
        try (Cursor c = db.rawQuery("SELECT card_id FROM collected_cards", null)) {
            while (c.moveToNext()) ownedIds.add(c.getString(0));
        }
        for (String[] row : CARD_POOL) {
            if (!ownedIds.contains(row[0])) unowned.add(row);
        }
        java.util.Random rnd = new java.util.Random();
        String[] picked = unowned.isEmpty()
                ? CARD_POOL[rnd.nextInt(CARD_POOL.length)]
                : unowned.get(rnd.nextInt(unowned.size()));

        ContentValues cv = new ContentValues();
        cv.put("card_id", picked[0]);
        cv.put("title", picked[1]);
        cv.put("subject", picked[2]);
        cv.put("rarity", picked[3]);
        cv.put("flavor_text", picked[4]);
        cv.put("obtained_at", System.currentTimeMillis());
        db.insertWithOnConflict("collected_cards", null, cv, SQLiteDatabase.CONFLICT_REPLACE);

        CardItem item = new CardItem();
        item.cardId = picked[0];
        item.title = picked[1];
        item.subject = picked[2];
        item.rarity = picked[3];
        item.flavorText = picked[4];
        item.owned = true;
        return item;
    }

    public List<CardItem> getAllCardsWithOwnership() {
        List<CardItem> list = new ArrayList<>();
        java.util.Set<String> ownedIds = new java.util.HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT card_id FROM collected_cards", null)) {
            while (c.moveToNext()) ownedIds.add(c.getString(0));
        }
        for (String[] row : CARD_POOL) {
            CardItem item = new CardItem();
            item.cardId = row[0];
            item.title = row[1];
            item.subject = row[2];
            item.rarity = row[3];
            item.flavorText = row[4];
            item.owned = ownedIds.contains(row[0]);
            list.add(item);
        }
        return list;
    }

    public List<RewardItem> getRewardItems() {
        List<RewardItem> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, title, cost_xp, redeemed_count FROM reward_items ORDER BY cost_xp ASC", null)) {
            while (c.moveToNext()) {
                RewardItem r = new RewardItem();
                r.id = c.getLong(0);
                r.title = c.getString(1);
                r.costXp = c.getInt(2);
                r.redeemedCount = c.getInt(3);
                list.add(r);
            }
        }
        return list;
    }

    public void addRewardItem(String title, int costXp) {
        if (title == null || title.trim().isEmpty() || costXp <= 0) return;
        ContentValues cv = new ContentValues();
        cv.put("title", title.trim());
        cv.put("cost_xp", costXp);
        getWritableDatabase().insertWithOnConflict("reward_items", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void deleteRewardItem(long id) {
        getWritableDatabase().delete("reward_items", "id=?", new String[]{String.valueOf(id)});
    }

    public boolean redeemReward(long rewardId) {
        SQLiteDatabase db = getWritableDatabase();
        String title = null;
        int cost = 0;
        int count = 0;
        try (Cursor c = db.rawQuery(
                "SELECT title, cost_xp, redeemed_count FROM reward_items WHERE id=?",
                new String[]{String.valueOf(rewardId)})) {
            if (c.moveToFirst()) {
                title = c.getString(0);
                cost = c.getInt(1);
                count = c.getInt(2);
            }
        }
        if (title == null) return false;
        int spendable = 0;
        try (Cursor c = db.rawQuery("SELECT spendable_xp FROM gamify_state WHERE id=1", null)) {
            if (c.moveToFirst()) spendable = c.getInt(0);
        }
        if (spendable < cost) return false;

        db.beginTransaction();
        try {
            ContentValues stCv = new ContentValues();
            stCv.put("spendable_xp", spendable - cost);
            db.update("gamify_state", stCv, "id=1", null);

            ContentValues rCv = new ContentValues();
            rCv.put("redeemed_count", count + 1);
            db.update("reward_items", rCv, "id=?", new String[]{String.valueOf(rewardId)});

            ContentValues vCv = new ContentValues();
            vCv.put("reward_title", title);
            vCv.put("cost_xp", cost);
            vCv.put("status", "pending");
            vCv.put("created_at", System.currentTimeMillis());
            db.insert("reward_vouchers", null, vCv);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public List<VoucherItem> getVouchers() {
        List<VoucherItem> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, reward_title, cost_xp, status, created_at FROM reward_vouchers ORDER BY created_at DESC LIMIT 20",
                null)) {
            while (c.moveToNext()) {
                VoucherItem v = new VoucherItem();
                v.id = c.getLong(0);
                v.rewardTitle = c.getString(1);
                v.costXp = c.getInt(2);
                v.status = c.getString(3);
                v.createdAt = c.getLong(4);
                list.add(v);
            }
        }
        return list;
    }

    public void verifyVoucher(long voucherId) {
        ContentValues cv = new ContentValues();
        cv.put("status", "verified");
        getWritableDatabase().update("reward_vouchers", cv, "id=?", new String[]{String.valueOf(voucherId)});
    }
}
