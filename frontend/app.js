import { createApiClient, NetworkError, explainError, substitutionDuration, buildFrame, parseCorrection } from './api.js';

const api = createApiClient();
const POLL_MS = 2000;   // contract: >= 1000 ms
const HEALTH_MS = 5000;

const state = {
  sessionId: '',
  snapshot: null,
  syncedAt: 0,
  durationMs: null,      // from GET /games, never hard-coded
  games: null,
  lastChakraDecision: '',
  writing: false,
  revision: 0,
  pollId: 0,
  logs: [],
};

const $ = (id) => document.getElementById(id);
const refs = {
  createSessionButton: $('createSessionButton'), startTimer: $('startTimer'), clearTimer: $('clearTimer'),
  slots: document.querySelectorAll('.slots button'),
  connectionBadge: $('connectionBadge'), errorPanel: $('errorPanel'), infoPanel: $('infoPanel'),
  sessionForm: $('sessionForm'), gameId: $('gameId'), closeSessionButton: $('closeSessionButton'),
  sessionState: $('sessionState'), roundLabel: $('roundLabel'), timerValue: $('timerValue'),
  timerState: $('timerState'), timerProgress: $('timerProgress'), opponentName: $('opponentName'),
  sessionIdLabel: $('sessionIdLabel'), nextRoundButton: $('nextRoundButton'), chakraPercent: $('chakraPercent'),
  chakraProgress: $('chakraProgress'), chakraDrop: $('chakraDrop'), chakraTrack: document.querySelector('.chakra-track'),
  chakraDecision: $('chakraDecision'), observationForm: $('observationForm'), observationButton: $('observationButton'),
  opponentInput: $('opponentInput'), opponentConfidence: $('opponentConfidence'), substitutionConfidence: $('substitutionConfidence'),
  chakraFill: $('chakraFill'), chakraConfidence: $('chakraConfidence'), correctionForm: $('correctionForm'),
  correctionButton: $('correctionButton'), correctionMs: $('correctionMs'), refreshButton: $('refreshButton'), eventLog: $('eventLog'),
  captureBadge: $('captureBadge'), captureDevice: $('captureDevice'), captureFps: $('captureFps'), captureMode: $('captureMode'),
  captureDescription: $('captureDescription'),
};

function showError(message) { refs.errorPanel.textContent = message; refs.errorPanel.hidden = !message; }
function showInfo(message) { refs.infoPanel.textContent = message; refs.infoPanel.hidden = !message; }
function setConnection(kind, text) { refs.connectionBadge.className = `badge badge-${kind}`; refs.connectionBadge.textContent = text; }
function formatSeconds(ms) { return (Math.max(0, ms) / 1000).toFixed(1).padStart(4, '0'); }
function nowLabel() { return new Date().toLocaleTimeString('zh-CN', { hour12: false }); }
function escapeHtml(value) { return String(value).replace(/[&<>'"]/g, (char) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', "'": '&#39;', '"': '&quot;' }[char])); }

function logEvent(text) {
  state.logs.unshift({ text, at: nowLabel() });
  state.logs = state.logs.slice(0, 12);
  refs.eventLog.innerHTML = state.logs.map((item) =>
    `<li><span>${escapeHtml(item.text)}</span><time>${item.at}</time></li>`).join('');
}

function isActive() { return Boolean(state.snapshot && state.snapshot.status === 'ACTIVE'); }

function setSessionControls() {
  const writable = isActive() && state.durationMs !== null && !state.writing;
  refs.createSessionButton.disabled = state.writing || isActive();
  refs.gameId.disabled = state.writing || isActive();
  refs.closeSessionButton.disabled = !writable;
  refs.startTimer.disabled = !writable || currentRemaining() > 0;
  refs.clearTimer.disabled = !writable || currentRemaining() <= 0;
  refs.nextRoundButton.disabled = !writable;
  refs.observationButton.disabled = !writable;
  refs.correctionButton.disabled = !writable;
  refs.refreshButton.disabled = state.writing || !state.sessionId;
}

// A late poll must not undo a correction or restore the previous round.
function runAction(action) {
  return async (event) => {
    event.preventDefault();
    if (state.writing) return;
    state.writing = true;
    state.revision++;
    setSessionControls();
    try {
      await action(event);
    } finally {
      state.writing = false;
      setSessionControls();
    }
  };
}

function updateSlots() {
  const fill = refs.chakraFill.value;
  for (const button of refs.slots) {
    const count = button.dataset.count;
    const selected = count === '' ? fill === '' : fill !== '' && Number(fill) === Number(count) / 4;
    button.setAttribute('aria-pressed', String(selected));
  }
}

function currentRemaining() {
  if (!state.snapshot) return 0;
  const { remainingMs, active } = state.snapshot.substitution;
  if (!active || !isActive()) return remainingMs;
  return Math.max(0, remainingMs - (performance.now() - state.syncedAt));
}

function render() {
  const snapshot = state.snapshot;
  const remaining = currentRemaining();
  refs.timerValue.textContent = formatSeconds(remaining);
  refs.roundLabel.textContent = snapshot ? `第 ${snapshot.round} 回合` : '第 0 回合';
  refs.opponentName.textContent = snapshot?.opponentName || '未识别';
  refs.sessionIdLabel.textContent = `Session: ${snapshot?.sessionId || '—'}`;
  refs.sessionState.textContent = snapshot ? `${snapshot.status} · ${snapshot.gameId}` : '尚未创建';
  const timerState = !snapshot ? '等待会话' : snapshot.status === 'CLOSED'
    ? '会话已关闭（最终状态）' : remaining > 0 ? '替身计时进行中' : '等待替身识别';
  if (refs.timerState.textContent !== timerState) refs.timerState.textContent = timerState;
  const percentLeft = state.durationMs ? remaining / state.durationMs * 100 : 0;
  refs.timerProgress.style.width = `${Math.min(100, Math.max(0, percentLeft))}%`;

  const chakra = snapshot?.chakra;
  if (!chakra || chakra.fillRatio === null || chakra.fillRatio === undefined) {
    refs.chakraPercent.textContent = '—'; refs.chakraProgress.style.width = '0%'; refs.chakraTrack.removeAttribute('aria-valuenow');
  } else {
    const percent = Math.round(chakra.fillRatio * 100);
    refs.chakraPercent.textContent = `${percent}%`;
    refs.chakraProgress.style.width = `${percent}%`; refs.chakraTrack.setAttribute('aria-valuenow', String(percent));
  }
  refs.chakraDrop.textContent = `最近下降 ${chakra ? `${Math.round((chakra.lastDecrease || 0) * 100)}%` : '—'}`;
  const chakraLabel = chakra?.initialized ? '已采集' : '未采集';
  refs.chakraDecision.textContent = state.lastChakraDecision ? `${chakraLabel} · ${state.lastChakraDecision}` : chakraLabel;
  renderCaptureStatus();
  setSessionControls();
}

function renderCaptureStatus() {
  // The browser page cannot inspect Android MediaProjection directly yet. Keep
  // this state explicit so the product never presents a simulated live stream.
  refs.captureBadge.textContent = '未连接';
  refs.captureBadge.className = 'capture-badge capture-badge-idle';
  refs.captureDevice.textContent = '未连接';
  refs.captureFps.textContent = '—';
  refs.captureMode.textContent = '手动回退';
  refs.captureDescription.textContent = 'Android 采集桥接已经过小米 15 实机验证。连接手机采集模块后，这里会显示实时状态，当前识别帧仍由下方手动入口提交。';
}

function applySnapshot(snapshot) {
  if (snapshot.sessionId !== state.snapshot?.sessionId || snapshot.round !== state.snapshot?.round) {
    state.lastChakraDecision = '';
    refs.observationForm.reset();
    refs.correctionForm.reset();
    updateSlots();
  }
  state.snapshot = snapshot;
  state.syncedAt = performance.now();
  render();
}

function startPolling() {
  stopPolling();
  state.pollId = window.setInterval(() => {
    if (!state.writing) refreshSnapshot(true);
  }, POLL_MS);
}
function stopPolling() { if (state.pollId) window.clearInterval(state.pollId); state.pollId = 0; }

function clearSession() {
  stopPolling();
  state.sessionId = ''; state.snapshot = null; state.lastChakraDecision = '';
  render();
}

/** Shared handling for the contract's frontend actions. Returns nothing; callers add specifics. */
async function handleError(error) {
  showError(explainError(error));
  if (error instanceof NetworkError) { setConnection('bad', '本机服务不可用'); return; }
  setConnection('good', '本机已连接');
  if (error.code === 'SESSION_NOT_FOUND') { clearSession(); logEvent('会话已失效，请重新创建'); }
  else if (error.code === 'SESSION_CLOSED' && isActive()) { await syncClosedSession(); }
  else if (error.code === 'INTERNAL_ERROR') { showInfo('可以稍后重试。'); }
}

async function checkHealth() {
  try { await api.health(); if (refs.connectionBadge.textContent !== '本机已连接') setConnection('good', '本机已连接'); }
  catch (error) { setConnection('bad', error instanceof NetworkError ? '本机服务不可用' : '服务异常'); }
}

async function loadGames() {
  state.games = await api.games();
  return state.games;
}

async function createSession() {
  if (isActive()) return;
  showError(''); showInfo('正在创建本机会话…'); setConnection('neutral', '连接中');
  const gameId = refs.gameId.value.trim();
  try {
    const games = await loadGames();
    const duration = substitutionDuration(games, gameId);
    if (duration === null) {
      setConnection('good', '本机已连接');
      showInfo(''); showError(`游戏“${gameId}”没有替身时长配置，无法开始。`);
      return;
    }
    const snapshot = await api.createSession(gameId);
    state.durationMs = duration;
    refs.startTimer.textContent = `手动计时 ${duration / 1000} 秒`;
    refs.correctionMs.max = String(duration);
    state.sessionId = snapshot.sessionId; state.lastChakraDecision = '';
    applySnapshot(snapshot);
    setConnection('good', '本机已连接');
    showInfo(`会话已创建，替身时长 ${duration / 1000} 秒。`);
    logEvent(`会话已创建 · ${snapshot.gameId}`);
    startPolling();
  } catch (error) {
    showInfo('');
    await handleError(error);
  }
}

async function refreshSnapshot(silent = false) {
  if (!state.sessionId) return;
  const revision = ++state.revision;
  try {
    const snapshot = await api.getSession(state.sessionId);
    if (revision !== state.revision) return;
    applySnapshot(snapshot);
    setConnection('good', '本机已连接');
    if (state.snapshot.status === 'CLOSED') {
      stopPolling();
      showError('');
      showInfo('会话已关闭，显示的是关闭时的最终状态。');
    }
    if (!silent) logEvent('快照已刷新');
  } catch (error) {
    if (revision !== state.revision) return;
    // Polling failures only update the badge, unless the session is gone.
    if (error instanceof NetworkError) { setConnection('bad', '本机服务不可用'); if (!silent) showError(explainError(error)); return; }
    if (error.code === 'SESSION_NOT_FOUND' || !silent) await handleError(error);
  }
}

async function submitObservation() {
  if (!isActive()) return;
  showError('');
  const { frame, errors } = buildFrame({
    round: state.snapshot.round,
    opponentName: refs.opponentInput.value,
    opponentConfidence: refs.opponentConfidence.value,
    substitutionConfidence: refs.substitutionConfidence.value,
    chakraFill: refs.chakraFill.value,
    chakraConfidence: refs.chakraConfidence.value,
  });
  if (errors.length) { showError(`以下字段必须是 0 到 1 之间的数字：${errors.join('、')}`); return; }
  try {
    const body = await api.observe(state.sessionId, frame);
    state.lastChakraDecision = body.chakraDecision;
    applySnapshot(body.snapshot);
    setConnection('good', '本机已连接');
    logEvent(`帧已处理 · 替身 ${body.substitutionDecision} · 查克拉 ${body.chakraDecision}`);
    if (body.substitutionDecision === 'STARTED') showInfo(`已启动 ${state.durationMs / 1000} 秒替身倒计时。`);
  } catch (error) {
    await handleError(error);
    if (error.code === 'ROUND_MISMATCH') await refreshSnapshot(true);
  }
}

async function nextRound() {
  if (!isActive()) return;
  showError('');
  try {
    const snapshot = await api.nextRound(state.sessionId);
    state.lastChakraDecision = '';
    applySnapshot(snapshot);
    logEvent(`进入第 ${snapshot.round} 回合`);
    showInfo('新回合已开始，名称、倒计时和查克拉基线已清空。');
  } catch (error) { await handleError(error); }
}

async function correctTimer(value) {
  if (!isActive()) return;
  showError('');
  const parsed = parseCorrection(value, state.durationMs);
  if (parsed.error) { showError(parsed.error); return; }
  try {
    const snapshot = await api.correct(state.sessionId, parsed.value);
    applySnapshot(snapshot);
    showInfo(parsed.value ? `已手动计时 ${parsed.value / 1000} 秒。` : '已清除替身倒计时。');
    logEvent(parsed.value === 0 ? '手动取消倒计时' : `手动校正为 ${snapshot.substitution.remainingMs}ms`);
  } catch (error) { await handleError(error); }
}

async function syncClosedSession() {
  // DELETE succeeded. Keep writes disabled even if the final GET fails.
  state.snapshot = null;
  showInfo('会话已关闭，正在同步最终状态。');
  render();
  await refreshSnapshot(false);
}

async function closeSession() {
  if (!isActive()) return;
  showError('');
  try {
    await api.closeSession(state.sessionId);
    logEvent('会话已关闭');
    await syncClosedSession();
  } catch (error) { await handleError(error); }
}

for (const button of refs.slots) {
  button.addEventListener('click', () => {
    const count = button.dataset.count;
    refs.chakraFill.value = count === '' ? '' : String(Number(count) / 4);
    refs.substitutionConfidence.value = '0';
    updateSlots();
  });
}
refs.chakraFill.addEventListener('input', updateSlots);
refs.sessionForm.addEventListener('submit', runAction(createSession));
refs.observationForm.addEventListener('submit', runAction(submitObservation));
refs.correctionForm.addEventListener('submit', runAction(() => correctTimer(refs.correctionMs.value)));
refs.startTimer.addEventListener('click', runAction(() => correctTimer(state.durationMs)));
refs.clearTimer.addEventListener('click', runAction(() => correctTimer(0)));
refs.nextRoundButton.addEventListener('click', runAction(nextRound));
refs.closeSessionButton.addEventListener('click', runAction(closeSession));
refs.refreshButton.addEventListener('click', () => refreshSnapshot(false));

window.setInterval(render, 100);
window.setInterval(checkHealth, HEALTH_MS);

async function initialize() {
  render();
  // Load game metadata at startup so every later timer and correction limit
  // comes from the substitution ability advertised by the backend.
  try {
    await loadGames();
    setConnection('good', '本机已连接');
    showInfo('游戏配置已加载，可以创建会话。');
  } catch (error) {
    setConnection('bad', error instanceof NetworkError ? '本机服务不可用' : '服务异常');
    showError(explainError(error));
  }
  await checkHealth();
}

initialize();
