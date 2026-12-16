import http from 'node:http';
import crypto from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { WebSocketServer, WebSocket } from 'ws';

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const DEFAULT_PAIR_TTL_MS = 5 * 60 * 1000;
const RATE_LIMIT_WINDOW_MS = 60 * 1000;
const RATE_LIMIT_MAX_ATTEMPTS = 5;
const HEARTBEAT_INTERVAL_MS = 25 * 1000;

function sha256Hex(value) {
  return crypto.createHash('sha256').update(value, 'utf8').digest('hex');
}

function timingSafeHexEqual(aHex, bHex) {
  if (typeof aHex !== 'string' || typeof bHex !== 'string') return false;
  const a = Buffer.from(aHex, 'utf8');
  const b = Buffer.from(bHex, 'utf8');
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

function generatePairingCode(length = 8) {
  const bytes = crypto.randomBytes(length);
  let out = '';
  for (let i = 0; i < length; i++) {
    out += CODE_ALPHABET[bytes[i] % CODE_ALPHABET.length];
  }
  return out;
}

function generateToken() {
  return crypto.randomBytes(32).toString('base64url');
}

function getClientIp(req) {
  const fwd = req.headers['x-forwarded-for'];
  if (typeof fwd === 'string' && fwd.trim().length > 0) {
    return fwd.split(',')[0].trim();
  }
  return req.socket?.remoteAddress || 'unknown';
}

function sendJson(ws, payload) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

export function createRelayServer(options = {}) {
  const pairTtlMs = options.pairTtlMs ?? DEFAULT_PAIR_TTL_MS;
  const rateLimitMax = options.rateLimitMax ?? RATE_LIMIT_MAX_ATTEMPTS;
  const rateLimitWindowMs = options.rateLimitWindowMs ?? RATE_LIMIT_WINDOW_MS;

  // pcId -> { pcId, pcName, fingerprintSha256, hostTokenHash, pcWs, phoneSockets: Map<deviceId, ws>, authorizedDevices: Map<deviceId, { deviceId, deviceName, tokenHash, issuedAtMs }> }
  const rooms = new Map();
  // code -> { code, pcId, expiresAtMs, used }
  const pairingCodes = new Map();
  // requestId -> { requestId, pcId, code, deviceId, deviceName, phoneWs, expiresAtMs }
  const pendingApprovals = new Map();
  // ip -> number[] timestamps
  const pairAttemptsByIp = new Map();

  function cleanupExpired() {
    const now = Date.now();
    for (const [code, entry] of pairingCodes.entries()) {
      if (entry.used || now > entry.expiresAtMs) {
        pairingCodes.delete(code);
      }
    }
    for (const [reqId, reqEntry] of pendingApprovals.entries()) {
      if (now > reqEntry.expiresAtMs) {
        pendingApprovals.delete(reqId);
      }
    }
    for (const [ip, list] of pairAttemptsByIp.entries()) {
      const fresh = list.filter((ts) => now - ts < rateLimitWindowMs);
      if (fresh.length === 0) pairAttemptsByIp.delete(ip);
      else pairAttemptsByIp.set(ip, fresh);
    }
  }

  function isRateLimited(ip) {
    const now = Date.now();
    const history = (pairAttemptsByIp.get(ip) || []).filter((ts) => now - ts < rateLimitWindowMs);
    history.push(now);
    pairAttemptsByIp.set(ip, history);
    return history.length > rateLimitMax;
  }

  function issuePairingCodeForRoom(room) {
    for (const [oldCode, entry] of pairingCodes.entries()) {
      if (entry.pcId === room.pcId) {
        pairingCodes.delete(oldCode);
      }
    }
    let code = generatePairingCode(8);
    while (pairingCodes.has(code)) {
      code = generatePairingCode(8);
    }
    const expiresAtMs = Date.now() + pairTtlMs;
    pairingCodes.set(code, {
      code,
      pcId: room.pcId,
      expiresAtMs,
      used: false,
    });
    return { code, expiresAtMs };
  }

  const server = http.createServer((req, res) => {
    if (req.url === '/health') {
      cleanupExpired();
      const body = JSON.stringify({
        ok: true,
        service: 'linkly-relay',
        rooms: rooms.size,
        activePairingCodes: pairingCodes.size,
      });
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(body);
      return;
    }

    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(
      JSON.stringify({
        service: 'linkly-relay',
        status: 'ready',
        websocket: true,
        health: '/health',
      })
    );
  });

  const wss = new WebSocketServer({
    server,
    maxPayload: 256 * 1024, // 256 KB ceiling protects against oversized frame abuse
  });

  const heartbeatTimer = setInterval(() => {
    cleanupExpired();
    for (const ws of wss.clients) {
      if (ws.isAlive === false) {
        ws.terminate();
        continue;
      }
      ws.isAlive = false;
      ws.ping();
    }
  }, HEARTBEAT_INTERVAL_MS);

  wss.on('close', () => {
    clearInterval(heartbeatTimer);
  });

  wss.on('connection', (ws, req) => {
    ws.isAlive = true;
    ws.on('pong', () => {
      ws.isAlive = true;
    });

    const clientIp = getClientIp(req);
    const meta = {
      role: null, // 'pc' | 'phone'
      pcId: null,
      deviceId: null,
    };
    ws._linklyMeta = meta;

    ws.on('message', (raw, isBinary) => {
      const currentMeta = ws._linklyMeta || meta;
      if (isBinary) {
        if (!currentMeta.pcId || !currentMeta.role) return;
        const room = rooms.get(currentMeta.pcId);
        if (!room) return;

        if (currentMeta.role === 'phone') {
          if (room.pcWs && room.pcWs.readyState === WebSocket.OPEN) {
            room.pcWs.send(raw, { binary: true });
          }
        } else if (currentMeta.role === 'pc') {
          const targetId = room.activeDeviceId;
          const targetWs = targetId ? room.phoneSockets.get(targetId) : null;
          if (targetWs && targetWs.readyState === WebSocket.OPEN) {
            targetWs.send(raw, { binary: true });
          }
        }
        return;
      }

      let msg;
      try {
        msg = JSON.parse(raw.toString('utf8'));
      } catch {
        sendJson(ws, { type: 'error', error: 'Invalid JSON control envelope' });
        return;
      }

      switch (msg.type) {
        case 'register_pc': {
          const pcId = String(msg.pcId || '').trim();
          const pcName = String(msg.pcName || 'Windows PC').trim().slice(0, 64);
          const fp = String(msg.fingerprintSha256 || '').trim().toLowerCase();
          if (!pcId || fp.length < 32) {
            sendJson(ws, { type: 'error', error: 'Missing pcId or TLS fingerprintSha256' });
            return;
          }

          let room = rooms.get(pcId);
          let hostToken = null;
          if (!room) {
            hostToken = typeof msg.hostToken === 'string' && msg.hostToken.length >= 24
              ? msg.hostToken
              : generateToken();
            room = {
              pcId,
              pcName,
              fingerprintSha256: fp,
              hostTokenHash: sha256Hex(hostToken),
              pcWs: ws,
              activeDeviceId: null,
              phoneSockets: new Map(),
              authorizedDevices: new Map(),
            };
            rooms.set(pcId, room);
          } else {
            const supplied = String(msg.hostToken || '');
            if (!supplied || !timingSafeHexEqual(sha256Hex(supplied), room.hostTokenHash)) {
              sendJson(ws, { type: 'error', error: 'Unauthorized hostToken for existing pcId' });
              return;
            }
            if (room.pcWs && room.pcWs !== ws && room.pcWs.readyState === WebSocket.OPEN) {
              room.pcWs.close(4001, 'Superseded by newer PC agent connection');
            }
            room.pcName = pcName;
            room.fingerprintSha256 = fp;
            room.pcWs = ws;
            hostToken = supplied;
          }

          // Rehydrate any authorized devices persisted on Windows DPAPI storage
          if (Array.isArray(msg.trustedDeviceHashes)) {
            for (const item of msg.trustedDeviceHashes) {
              if (item && typeof item.deviceId === 'string' && typeof item.tokenHash === 'string') {
                if (!room.authorizedDevices.has(item.deviceId)) {
                  room.authorizedDevices.set(item.deviceId, {
                    deviceId: item.deviceId,
                    deviceName: String(item.deviceName || 'Trusted Phone').slice(0, 64),
                    tokenHash: item.tokenHash,
                    issuedAtMs: Date.now(),
                  });
                }
              }
            }
          }

          currentMeta.role = 'pc';
          currentMeta.pcId = pcId;

          const { code, expiresAtMs } = issuePairingCodeForRoom(room);
          sendJson(ws, {
            type: 'pc_registered',
            pcId,
            hostToken,
            code,
            expiresAtMs,
            ttlSeconds: Math.round((expiresAtMs - Date.now()) / 1000),
          });
          break;
        }

        case 'refresh_code': {
          if (currentMeta.role !== 'pc' || !currentMeta.pcId) return;
          const room = rooms.get(currentMeta.pcId);
          if (!room || room.pcWs !== ws) return;
          const { code, expiresAtMs } = issuePairingCodeForRoom(room);
          sendJson(ws, {
            type: 'pairing_code',
            code,
            expiresAtMs,
            ttlSeconds: Math.round((expiresAtMs - Date.now()) / 1000),
          });
          break;
        }

        case 'pair_request': {
          cleanupExpired();
          if (isRateLimited(clientIp)) {
            sendJson(ws, {
              type: 'pair_error',
              error: 'Rate limit exceeded (max 5 attempts/minute). Wait before retrying.',
            });
            return;
          }

          const code = String(msg.code || '').trim().toUpperCase().replace(/[^A-Z0-9]/g, '');
          const deviceId = String(msg.deviceId || '').trim();
          const deviceName = String(msg.deviceName || 'Android Phone').trim().slice(0, 64);
          const phoneEcdhPubB64 = String(msg.phoneEcdhPubB64 || '').trim();
          const expectedFp = String(msg.expectedFingerprintSha256 || '').trim().toLowerCase();

          if (!code || !deviceId || !phoneEcdhPubB64) {
            sendJson(ws, { type: 'pair_error', error: 'Missing code, deviceId, or ECDH key.' });
            return;
          }

          const entry = pairingCodes.get(code);
          if (!entry || entry.used || Date.now() > entry.expiresAtMs) {
            sendJson(ws, { type: 'pair_error', error: 'Pairing code invalid or expired.' });
            return;
          }

          const room = rooms.get(entry.pcId);
          if (!room || !room.pcWs || room.pcWs.readyState !== WebSocket.OPEN) {
            sendJson(ws, { type: 'pair_error', error: 'Target PC agent is offline.' });
            return;
          }

          if (expectedFp && expectedFp !== room.fingerprintSha256) {
            sendJson(ws, { type: 'pair_error', error: 'PC certificate fingerprint mismatch.' });
            return;
          }

          const requestId = crypto.randomUUID();
          pendingApprovals.set(requestId, {
            requestId,
            pcId: room.pcId,
            code,
            deviceId,
            deviceName,
            phoneWs: ws,
            phoneEcdhPubB64,
            expiresAtMs: Math.min(entry.expiresAtMs, Date.now() + 90 * 1000),
          });

          sendJson(ws, { type: 'pair_pending', pcName: room.pcName });
          sendJson(room.pcWs, {
            type: 'pair_approval_request',
            requestId,
            code,
            deviceId,
            deviceName,
            remoteIp: clientIp,
            phoneEcdhPubB64,
          });
          break;
        }

        case 'pair_decision': {
          if (currentMeta.role !== 'pc' || !currentMeta.pcId) return;
          const room = rooms.get(currentMeta.pcId);
          if (!room || room.pcWs !== ws) return;

          const requestId = String(msg.requestId || '').trim();
          const reqEntry = pendingApprovals.get(requestId);
          if (!reqEntry || reqEntry.pcId !== currentMeta.pcId) {
            sendJson(ws, { type: 'error', error: 'Pairing approval request expired or missing.' });
            return;
          }
          pendingApprovals.delete(requestId);

          const codeEntry = pairingCodes.get(reqEntry.code);
          if (codeEntry) {
            codeEntry.used = true;
            pairingCodes.delete(reqEntry.code);
          }

          if (!msg.approved) {
            sendJson(reqEntry.phoneWs, {
              type: 'pair_denied',
              reason: 'Pairing request declined on Windows PC.',
            });
            return;
          }

          const deviceToken = generateToken();
          const tokenHash = sha256Hex(deviceToken);
          room.authorizedDevices.set(reqEntry.deviceId, {
            deviceId: reqEntry.deviceId,
            deviceName: reqEntry.deviceName,
            tokenHash,
            issuedAtMs: Date.now(),
          });

          const existingPhone = room.phoneSockets.get(reqEntry.deviceId);
          if (existingPhone && existingPhone !== reqEntry.phoneWs && existingPhone.readyState === WebSocket.OPEN) {
            existingPhone.close(4001, 'Superseded by new session');
          }
          room.phoneSockets.set(reqEntry.deviceId, reqEntry.phoneWs);
          room.activeDeviceId = reqEntry.deviceId;
          reqEntry.phoneWs._linklyMeta = { role: 'phone', pcId: room.pcId, deviceId: reqEntry.deviceId };

          sendJson(reqEntry.phoneWs, {
            type: 'pair_approved',
            pcId: room.pcId,
            pcName: room.pcName,
            fingerprintSha256: room.fingerprintSha256,
            deviceId: reqEntry.deviceId,
            deviceToken,
            tokenHash,
            pcEcdhPubB64: String(msg.pcEcdhPubB64 || ''),
            saltB64: String(msg.saltB64 || ''),
            screenWidth: Number(msg.screenWidth || 1920),
            screenHeight: Number(msg.screenHeight || 1080),
          });
          sendJson(ws, {
            type: 'device_authorized',
            deviceId: reqEntry.deviceId,
            deviceName: reqEntry.deviceName,
            tokenHash,
          });
          break;
        }

        case 'auth_connect': {
          const role = String(msg.role || '');
          const pcId = String(msg.pcId || '').trim();
          const token = String(msg.token || '');
          const room = rooms.get(pcId);
          if (!room || !token) {
            sendJson(ws, { type: 'auth_error', error: 'Unknown session room or missing token.' });
            return;
          }

          if (role === 'pc') {
            if (!timingSafeHexEqual(sha256Hex(token), room.hostTokenHash)) {
              sendJson(ws, { type: 'auth_error', error: 'Invalid host token.' });
              return;
            }
            if (room.pcWs && room.pcWs !== ws && room.pcWs.readyState === WebSocket.OPEN) {
              room.pcWs.close(4001, 'Superseded by newer PC connection');
            }
            room.pcWs = ws;
            currentMeta.role = 'pc';
            currentMeta.pcId = pcId;
            sendJson(ws, { type: 'auth_ok', role: 'pc', pcId });
            return;
          }

          if (role === 'phone') {
            const deviceId = String(msg.deviceId || '').trim();
            const dev = room.authorizedDevices.get(deviceId);
            if (!dev || !timingSafeHexEqual(sha256Hex(token), dev.tokenHash)) {
              sendJson(ws, { type: 'auth_error', error: 'Device token revoked or unauthorized.' });
              return;
            }
            if (!room.pcWs || room.pcWs.readyState !== WebSocket.OPEN) {
              sendJson(ws, { type: 'auth_error', error: 'Target PC is currently offline.' });
              return;
            }
            const oldPhone = room.phoneSockets.get(deviceId);
            if (oldPhone && oldPhone !== ws && oldPhone.readyState === WebSocket.OPEN) {
              oldPhone.close(4001, 'Superseded by reconnect');
            }
            room.phoneSockets.set(deviceId, ws);
            room.activeDeviceId = deviceId;
            currentMeta.role = 'phone';
            currentMeta.pcId = pcId;
            currentMeta.deviceId = deviceId;

            sendJson(room.pcWs, {
              type: 'session_offer',
              deviceId,
              deviceName: dev.deviceName,
              phoneEcdhPubB64: String(msg.phoneEcdhPubB64 || ''),
            });
            break;
          }

          sendJson(ws, { type: 'auth_error', error: 'Unsupported role' });
          break;
        }

        case 'session_answer': {
          if (currentMeta.role !== 'pc' || !currentMeta.pcId) return;
          const room = rooms.get(currentMeta.pcId);
          if (!room || room.pcWs !== ws) return;
          const deviceId = String(msg.deviceId || room.activeDeviceId || '');
          const phoneWs = room.phoneSockets.get(deviceId);
          if (phoneWs && phoneWs.readyState === WebSocket.OPEN) {
            sendJson(phoneWs, {
              type: 'auth_ok',
              role: 'phone',
              pcId: room.pcId,
              pcName: room.pcName,
              fingerprintSha256: room.fingerprintSha256,
              pcEcdhPubB64: String(msg.pcEcdhPubB64 || ''),
              saltB64: String(msg.saltB64 || ''),
              screenWidth: Number(msg.screenWidth || 1920),
              screenHeight: Number(msg.screenHeight || 1080),
            });
          }
          break;
        }

        case 'revoke_device': {
          if (currentMeta.role !== 'pc' || !currentMeta.pcId) return;
          const room = rooms.get(currentMeta.pcId);
          if (!room || room.pcWs !== ws) return;
          const deviceId = String(msg.deviceId || '').trim();
          room.authorizedDevices.delete(deviceId);
          const phoneWs = room.phoneSockets.get(deviceId);
          room.phoneSockets.delete(deviceId);
          if (room.activeDeviceId === deviceId) {
            room.activeDeviceId = null;
          }
          if (phoneWs && phoneWs.readyState === WebSocket.OPEN) {
            sendJson(phoneWs, { type: 'revoked', reason: 'Access revoked by Windows PC.' });
            phoneWs.close(4003, 'Device revoked');
          }
          sendJson(ws, { type: 'device_revoked', deviceId });
          break;
        }

        default:
          sendJson(ws, { type: 'error', error: `Unknown message type: ${String(msg.type || '')}` });
      }
    });

    ws.on('close', () => {
      const m = ws._linklyMeta || meta;
      if (!m.pcId) return;
      const room = rooms.get(m.pcId);
      if (!room) return;
      if (m.role === 'pc' && room.pcWs === ws) {
        room.pcWs = null;
        for (const phoneWs of room.phoneSockets.values()) {
          sendJson(phoneWs, { type: 'peer_status', online: false, reason: 'PC disconnected' });
        }
      } else if (m.role === 'phone' && m.deviceId) {
        if (room.phoneSockets.get(m.deviceId) === ws) {
          room.phoneSockets.delete(m.deviceId);
        }
        if (room.activeDeviceId === m.deviceId) {
          room.activeDeviceId = null;
        }
        if (room.pcWs && room.pcWs.readyState === WebSocket.OPEN) {
          sendJson(room.pcWs, { type: 'peer_status', online: false, deviceId: m.deviceId });
        }
      }
    });
  });

  return { server, wss, rooms, pairingCodes };
}

const isEntrypoint =
  process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;

if (isEntrypoint) {
  const port = Number(process.env.PORT || 8080);
  const { server } = createRelayServer();
  server.listen(port, '0.0.0.0', () => {
    console.log(`[linkly-relay] Listening on port ${port} (HTTP /health + WSS)`);
  });
}
