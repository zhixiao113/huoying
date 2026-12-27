// API client for collaboration/api_spec.md v1. Only paths and fields listed there are used.
export const API_BASE = 'http://127.0.0.1:18766/api/v1';
export const SUBSTITUTION_ABILITY_ID = 'substitution';

/** Thrown when fetch itself fails (service down, connection refused). Not an API error code. */
export class NetworkError extends Error {
  constructor(cause) { super('本机服务不可用'); this.name = 'NetworkError'; this.cause = cause; }
}

/** HTTP error that follows the contract error format. */
export class ApiError extends Error {
  constructor(status, code, message, details) {
    super(message || code);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.details = details && typeof details === 'object' ? details : {};
  }
}

export function createApiClient(fetchImpl = (...args) => fetch(...args), base = API_BASE) {
  async function request(method, path, body) {
    const init = { method };
    // Content-Type only when a body is sent. rounds/next and DELETE send no body.
    if (body !== undefined) {
      init.headers = { 'Content-Type': 'application/json' };
      init.body = JSON.stringify(body);
    }
    let response;
    try {
      response = await fetchImpl(`${base}${path}`, init);
    } catch (cause) {
      throw new NetworkError(cause);
    }
    if (response.status === 204) return null;
    let payload = null;
    try { payload = await response.json(); } catch { payload = null; }
    if (!response.ok) {
      const error = payload && payload.error;
      if (error && typeof error.code === 'string') {
        throw new ApiError(response.status, error.code, error.message, error.details);
      }
      // Body outside the contract: keep the HTTP status, do not invent a contract code.
      throw new ApiError(response.status, 'UNEXPECTED_RESPONSE', `HTTP ${response.status}`, {});
    }
    if (!payload || payload.apiVersion !== 1) {
      throw new ApiError(response.status, 'API_VERSION_MISMATCH', 'apiVersion is not 1', {});
    }
    return payload;
  }

  const sessionPath = (id) => `/sessions/${encodeURIComponent(id)}`;

  return {
    health: () => request('GET', '/health'),
    games: () => request('GET', '/games'),
    createSession: (gameId) => request('POST', '/sessions', { gameId }),
    getSession: (id) => request('GET', sessionPath(id)),
    observe: (id, frame) => request('POST', `${sessionPath(id)}/observations`, frame),
    nextRound: (id) => request('POST', `${sessionPath(id)}/rounds/next`),
    correct: (id, remainingMs) => request('POST', `${sessionPath(id)}/correction`, { remainingMs }),
    closeSession: (id) => request('DELETE', sessionPath(id)),
  };
}

/** durationMs of the substitution ability for a game, or null if /games does not list it. */
export function substitutionDuration(gamesResponse, gameId) {
  const game = (gamesResponse?.items || []).find((item) => item.id === gameId);
  const ability = (game?.abilities || []).find((item) => item.id === SUBSTITUTION_ABILITY_ID);
  return Number.isInteger(ability?.durationMs) && ability.durationMs > 0 ? ability.durationMs : null;
}

/** Builds a FrameObservationRequest. All four top-level keys are always present. */
export function buildFrame({ round, opponentName, opponentConfidence, substitutionConfidence, chakraFill, chakraConfidence }) {
  const errors = [];
  const ratio = (value, field) => {
    const n = Number(value);
    if (value === '' || value === null || value === undefined || !Number.isFinite(n) || n < 0 || n > 1) errors.push(field);
    return n;
  };
  const frame = {
    round,
    opponent: { name: String(opponentName ?? '').trim(), confidence: ratio(opponentConfidence, 'opponent.confidence') },
    substitutionConfidence: ratio(substitutionConfidence, 'substitutionConfidence'),
    chakra: null,
  };
  const fillText = String(chakraFill ?? '').trim();
  if (fillText !== '') {
    frame.chakra = { fillRatio: ratio(fillText, 'chakra.fillRatio'), confidence: ratio(chakraConfidence, 'chakra.confidence') };
  }
  return { frame, errors };
}

/** Validates a correction value: JSON integer in [0, durationMs]. */
export function parseCorrection(text, durationMs) {
  const trimmed = String(text ?? '').trim();
  if (!/^\d+$/.test(trimmed)) return { error: '请输入 0 或正整数毫秒' };
  const value = Number(trimmed);
  if (durationMs !== null && value > durationMs) return { error: `不能超过 ${durationMs} 毫秒` };
  return { value };
}

const ERROR_TEXT = {
  INVALID_REQUEST: '请求参数不符合约定，请检查输入。',
  GAME_NOT_FOUND: '找不到该游戏配置。',
  SESSION_NOT_FOUND: '会话不存在（可能后端已重启），请重新创建。',
  ROUTE_NOT_FOUND: '前端调用了契约外的路径，这是前端缺陷。',
  METHOD_NOT_ALLOWED: '前端使用了错误的请求方法，这是前端缺陷。',
  UNSUPPORTED_MEDIA_TYPE: '前端请求格式错误，这是前端缺陷。',
  ROUND_MISMATCH: '识别帧属于旧回合，已刷新当前状态。',
  SESSION_CLOSED: '会话已关闭，只能查看最终状态。',
  RECOGNITION_REJECTED: '识别结果被领域规则拒绝，可以继续采集。',
  INTERNAL_ERROR: '本机服务发生错误，请稍后重试。',
  API_VERSION_MISMATCH: '后端 API 版本与前端不一致。',
};

/** Chinese text by code. The server message is never shown to the user. */
export function explainError(error) {
  if (error instanceof NetworkError) return '本机服务不可用，请先启动后端。';
  const base = ERROR_TEXT[error?.code] || `请求失败（HTTP ${error?.status ?? '?'}，${error?.code ?? '未知错误'}）。`;
  const details = error?.details || {};
  const extra = [];
  if (typeof details.field === 'string') extra.push(`字段：${details.field}`);
  if (Number.isInteger(details.maxRemainingMs)) extra.push(`上限：${details.maxRemainingMs} 毫秒`);
  return extra.length ? `${base}（${extra.join('，')}）` : base;
}
