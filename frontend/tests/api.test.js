// Contract tests for frontend/api.js against collaboration/api_spec.md v1.
// Run with: node --test tests/   (Node 18+, no dependencies)
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  createApiClient, NetworkError, ApiError, explainError,
  substitutionDuration, buildFrame, parseCorrection,
} from '../api.js';

const BASE = 'http://127.0.0.1:18766/api/v1';
const SID = '4f6f2b56-6c9a-4bf5-bf40-b6b4b8e9a3bc';

function fakeFetch(status, body) {
  const calls = [];
  const impl = async (url, init) => {
    calls.push({ url, init });
    return {
      status,
      ok: status >= 200 && status < 300,
      json: async () => { if (body === undefined) throw new SyntaxError('no body'); return body; },
    };
  };
  return { impl, calls };
}

const snapshot = {
  apiVersion: 1, sessionId: SID, gameId: 'huoying', status: 'ACTIVE', round: 1, opponentName: '',
  substitution: { remainingMs: 0, active: false },
  chakra: { fillRatio: null, lastDecrease: 0, initialized: false },
};

test('only contract paths and methods are used', async () => {
  const { impl, calls } = fakeFetch(200, snapshot);
  const api = createApiClient(impl);
  await api.health();
  await api.games();
  await api.getSession(SID);
  await api.observe(SID, {});
  await api.nextRound(SID);
  await api.correct(SID, 3000);
  assert.deepEqual(calls.map((c) => `${c.init.method} ${c.url.slice(BASE.length)}`), [
    'GET /health', 'GET /games', `GET /sessions/${SID}`, `POST /sessions/${SID}/observations`,
    `POST /sessions/${SID}/rounds/next`, `POST /sessions/${SID}/correction`,
  ]);
});

test('POST /sessions sends only gameId with JSON content type', async () => {
  const { impl, calls } = fakeFetch(201, snapshot);
  await createApiClient(impl).createSession('huoying');
  assert.equal(calls[0].init.headers['Content-Type'], 'application/json');
  assert.deepEqual(JSON.parse(calls[0].init.body), { gameId: 'huoying' });
});

test('rounds/next and DELETE send no body and no Content-Type', async () => {
  const next = fakeFetch(200, snapshot);
  await createApiClient(next.impl).nextRound(SID);
  assert.equal(next.calls[0].init.body, undefined);
  assert.equal(next.calls[0].init.headers, undefined);

  const del = fakeFetch(204);
  const result = await createApiClient(del.impl).closeSession(SID);
  assert.equal(result, null);
  assert.equal(del.calls[0].init.method, 'DELETE');
  assert.equal(del.calls[0].init.body, undefined);
});

test('correction sends an integer remainingMs only', async () => {
  const { impl, calls } = fakeFetch(200, snapshot);
  await createApiClient(impl).correct(SID, 3000);
  assert.deepEqual(JSON.parse(calls[0].init.body), { remainingMs: 3000 });
});

test('fetch failure becomes NetworkError, not an API code', async () => {
  const api = createApiClient(async () => { throw new TypeError('Failed to fetch'); });
  await assert.rejects(api.health(), (error) => error instanceof NetworkError);
  assert.match(explainError(new NetworkError()), /本机服务不可用/);
});

test('contract error body is parsed into ApiError with details', async () => {
  const { impl } = fakeFetch(409, {
    apiVersion: 1, error: { code: 'ROUND_MISMATCH', message: 'x', details: { currentRound: 2 } },
  });
  await assert.rejects(createApiClient(impl).observe(SID, {}), (error) =>
    error instanceof ApiError && error.status === 409 && error.code === 'ROUND_MISMATCH' && error.details.currentRound === 2);
});

test('non-contract error body does not invent a contract code', async () => {
  const { impl } = fakeFetch(502, undefined);
  await assert.rejects(createApiClient(impl).health(), (error) =>
    error.code === 'UNEXPECTED_RESPONSE' && error.status === 502);
});

test('apiVersion other than 1 is rejected', async () => {
  const { impl } = fakeFetch(200, { ...snapshot, apiVersion: 2 });
  await assert.rejects(createApiClient(impl).getSession(SID), (error) => error.code === 'API_VERSION_MISMATCH');
});

test('every server-returned contract code has Chinese text', () => {
  for (const code of ['INVALID_REQUEST', 'GAME_NOT_FOUND', 'SESSION_NOT_FOUND', 'ROUTE_NOT_FOUND',
    'METHOD_NOT_ALLOWED', 'ROUND_MISMATCH', 'SESSION_CLOSED', 'UNSUPPORTED_MEDIA_TYPE', 'INTERNAL_ERROR']) {
    const text = explainError(new ApiError(400, code, 'server message', {}));
    assert.doesNotMatch(text, /server message/, code);
    assert.doesNotMatch(text, /HTTP/, code);
  }
});

test('explainError shows documented details keys only', () => {
  const text = explainError(new ApiError(400, 'INVALID_REQUEST', '', { field: 'chakra.fillRatio', maxRemainingMs: 15000, secret: 'x' }));
  assert.match(text, /chakra\.fillRatio/);
  assert.match(text, /15000/);
  assert.doesNotMatch(text, /secret|x）/);
});

test('substitutionDuration reads durationMs from /games', () => {
  const games = { apiVersion: 1, items: [{ id: 'huoying', name: '火影忍者', abilities: [{ id: 'substitution', durationMs: 15000 }] }] };
  assert.equal(substitutionDuration(games, 'huoying'), 15000);
  assert.equal(substitutionDuration(games, 'other'), null);
  assert.equal(substitutionDuration({ items: [{ id: 'huoying', abilities: [] }] }, 'huoying'), null);
});

test('buildFrame always has four top-level keys and chakra null when empty', () => {
  const { frame, errors } = buildFrame({ round: 1, opponentName: ' 宇智波鼬 ', opponentConfidence: '0.96',
    substitutionConfidence: '0.94', chakraFill: '', chakraConfidence: '0.9' });
  assert.deepEqual(errors, []);
  assert.deepEqual(Object.keys(frame).sort(), ['chakra', 'opponent', 'round', 'substitutionConfidence']);
  assert.equal(frame.chakra, null);
  assert.equal(frame.opponent.name, '宇智波鼬');
  assert.ok('chakra' in JSON.parse(JSON.stringify(frame)));
});

test('buildFrame flags out-of-range values', () => {
  const { errors, frame } = buildFrame({ round: 1, opponentName: '', opponentConfidence: '1.2',
    substitutionConfidence: '', chakraFill: '0.5', chakraConfidence: '-1' });
  assert.deepEqual(errors, ['opponent.confidence', 'substitutionConfidence', 'chakra.confidence']);
  assert.equal(frame.opponent.name, '');
});

test('parseCorrection accepts integers in [0, durationMs] only', () => {
  assert.deepEqual(parseCorrection('0', 15000), { value: 0 });
  assert.deepEqual(parseCorrection('15000', 15000), { value: 15000 });
  assert.ok(parseCorrection('15001', 15000).error);
  assert.ok(parseCorrection('3000.5', 15000).error);
  assert.ok(parseCorrection('-1', 15000).error);
  assert.ok(parseCorrection('', 15000).error);
});
