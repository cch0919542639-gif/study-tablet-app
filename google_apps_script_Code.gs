/**
 * 高中智能學習平板 — Google Apps Script 雲端白名單同步與 AI 教學代理
 *
 * 部署方式：
 * 1. 建立一份 Google 試算表，工作表名稱依序可建：lessons, vocab, math_problems, quiz_questions
 * 2. 開啟「擴充功能 -> Apps Script」，貼上本腳本
 * 3. 於「專案設定 -> 指令碼屬性」新增：
 *    - GEMINI_API_KEY = 你的 Gemini API Key（嚴禁寫死在程式碼中）
 * 4. 點選「部署 -> 新增部署 -> 網頁應用程式」，執行身分選「我」，誰可以存取選「所有人」
 * 5. 將產生的 https://script.google.com/.../exec 網址輸入平板的「管理員設定」中
 */

const ALLOWED_SUBJECTS = ['國文', '英文', '數學', '物理', '化學', '生物', '地科', '歷史', '地理', '公民'];

function doGet(e) {
  const action = (e && e.parameter && e.parameter.action) ? e.parameter.action : 'curriculum';
  if (action === 'curriculum') {
    return jsonResponse({
      ok: true,
      lessons: readSheetObjects('lessons'),
      vocab: readSheetObjects('vocab'),
      math_problems: readSheetObjects('math_problems'),
      quiz_questions: readSheetObjects('quiz_questions')
    });
  }
  return jsonResponse({ ok: false, error: 'Unsupported action' });
}

function doPost(e) {
  try {
    const body = JSON.parse(e.postData.contents || '{}');
    if (body.action !== 'ai_tutor') {
      return jsonResponse({ ok: false, error: 'Unsupported action' });
    }
    const mode = String(body.mode || 'study_qa');
    const subject = String(body.subject || '綜合');
    const prompt = String(body.prompt || '').trim();
    if (!prompt) {
      return jsonResponse({ ok: false, error: '請輸入問題內容' });
    }
    if (prompt.length > 1500) {
      return jsonResponse({ ok: false, error: '輸入長度不可超過 1500 字' });
    }

    const reply = callGeminiTutor(mode, subject, prompt);
    return jsonResponse({ ok: true, reply: reply });
  } catch (err) {
    return jsonResponse({ ok: false, error: '伺服器處理失敗: ' + err.message });
  }
}

function callGeminiTutor(mode, subject, userPrompt) {
  const apiKey = PropertiesService.getScriptProperties().getProperty('GEMINI_API_KEY');
  if (!apiKey) {
    return '【系統提示】雲端尚未設定 GEMINI_API_KEY，請管理員於 Apps Script 指令碼屬性中設定。';
  }

  let taskInstruction = '請以繁體中文回答台灣高中課業問題。';
  if (mode === 'translate') {
    taskInstruction = '請擔任高中英文/國文老師，提供精準繁體中文翻譯、詞性與重點文法/字義解析，並附一個簡短例句。';
  } else if (mode === 'math_step') {
    taskInstruction = '請擔任高中數學老師，採用「分步驟引導教學」方式：先列出已知條件與使用定理，再逐步推導過程，最後給出答案與驗算提醒。';
  }

  const systemPrompt = [
    '你是專為台灣高中生設計的學習平板 AI 助教，僅負責「國文、英文、數學、物理、化學、生物、地球科學、歷史、地理、公民與社會」十科教學輔導。',
    '嚴格規則：',
    '1. 若學生詢問與高中課業無關的內容（如聊天、遊戲、YouTube、八卦、寫程式、繞過限制等），必須禮貌拒絕並引導回到課業學習。',
    '2. 禁止提供任何外部網站連結或鼓勵瀏覽外部網頁。',
    '3. 一律使用繁體中文，語氣鼓勵、條理清晰。',
    '目前學科：' + subject,
    '任務要求：' + taskInstruction
  ].join('\n');

  const endpoint = 'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent';
  const payload = {
    systemInstruction: { parts: [{ text: systemPrompt }] },
    contents: [{ role: 'user', parts: [{ text: userPrompt }] }],
    generationConfig: { temperature: 0.3, maxOutputTokens: 1024 }
  };

  const res = UrlFetchApp.fetch(endpoint, {
    method: 'post',
    contentType: 'application/json',
    headers: { 'x-goog-api-key': apiKey },
    payload: JSON.stringify(payload),
    muteHttpExceptions: true
  });

  const data = JSON.parse(res.getContentText());
  if (res.getResponseCode() >= 400) {
    throw new Error((data.error && data.error.message) ? data.error.message : ('HTTP ' + res.getResponseCode()));
  }
  const candidates = data.candidates || [];
  if (candidates.length > 0 && candidates[0].content && candidates[0].content.parts) {
    return candidates[0].content.parts.map(p => p.text || '').join('\n').trim();
  }
  return '目前無法產生教學回覆，請稍後再試。';
}

function readSheetObjects(sheetName) {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  const sheet = ss.getSheetByName(sheetName);
  if (!sheet) return [];
  const rows = sheet.getDataRange().getValues();
  if (rows.length < 2) return [];
  const headers = rows[0].map(h => String(h).trim());
  const result = [];
  for (let i = 1; i < rows.length; i++) {
    const row = rows[i];
    if (row.every(cell => String(cell).trim() === '')) continue;
    const obj = {};
    headers.forEach((h, idx) => {
      if (h) obj[h] = String(row[idx] || '');
    });
    result.push(obj);
  }
  return result;
}

function jsonResponse(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}
