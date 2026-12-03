/**
 * Cloudflare Worker - Edge Firewall & Reverse Proxy for Monopoly Webgame
 *
 * Chức năng:
 * 1. CORS Preflight handling
 * 2. Method Whitelisting (GET, POST, OPTIONS, Upgrade WebSocket)
 * 3. Path Whitelisting & Scanner Drop (.php, .env, ../, wp-admin)
 * 4. User-Agent malicious detection
 * 5. Content-Length payload protection (<= 100KB)
 * 6. Content-Type enforcement for POST requests (application/json)
 * 7. Pre-validation JWT Token format
 * 8. WebSocket upgrade forwarding
 * 9. Origin Shielding injection (X-Origin-Verify)
 */

export interface Env {
  ORIGIN_URL: string;
  ORIGIN_SECRET_KEY?: string;
  ALLOW_INSECURE_ORIGIN?: string;
}

function isLocalOrigin(originBase: string): boolean {
  try {
    const parsed = new URL(originBase);
    return parsed.hostname === 'localhost' || parsed.hostname === '127.0.0.1';
  } catch {
    return false;
  }
}

const MALICIOUS_PATH_REGEX = /\.(php|asp|aspx|jsp|env|git|yml|yaml|config|ini|sh|bak|swp)|wp-admin|phpmyadmin|cgi-bin|\/\.\./i;
const MALICIOUS_UA_REGEX = /(sqlmap|nikto|nmap|masscan|zgrab|acunetix|gobuster|dirbuster)/i;
const ALLOWED_METHODS = new Set(['GET', 'POST', 'OPTIONS']);
const JWT_FORMAT_REGEX = /^Bearer\s+[A-Za-z0-9-_]+\.[A-Za-z0-9-_]+\.[A-Za-z0-9-_]+$/;

const EXPOSE_HEADERS = 'X-Monopoly-Origin, X-App-Error-Code, X-Edge-Protected-By';

function jsonErrorResponse(
  status: number,
  error: string,
  message: string,
  extraHeaders: Record<string, string> = {}
): Response {
  return new Response(
    JSON.stringify({
      error,
      message,
    }),
    {
      status,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Expose-Headers': EXPOSE_HEADERS,
        'Cache-Control': 'no-store',
        'X-Edge-Protected-By': 'Cloudflare-Worker-Firewall',
        ...extraHeaders,
      },
    }
  );
}

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();

    // 1. Xử lý CORS Preflight (OPTIONS)
    if (method === 'OPTIONS') {
      return handleCorsPreflight(request);
    }

    // 2. Lọc HTTP Method (Method Whitelisting)
    if (!ALLOWED_METHODS.has(method)) {
      return jsonErrorResponse(405, 'METHOD_NOT_ALLOWED', `Method ${method} is not allowed`, {
        Allow: 'GET, POST, OPTIONS',
      });
    }

    // 3. Quét phát hiện mã độc & đường dẫn rác (Scanner Drop)
    if (MALICIOUS_PATH_REGEX.test(path)) {
      console.warn(`[FIREWALL DROP] Blocked suspicious path: ${path} from IP: ${request.headers.get('CF-Connecting-IP')}`);
      return jsonErrorResponse(404, 'NOT_FOUND', 'Not Found');
    }

    // 4. Kiểm tra User-Agent
    const userAgent = request.headers.get('User-Agent') || '';
    if (!userAgent || MALICIOUS_UA_REGEX.test(userAgent)) {
      return jsonErrorResponse(403, 'FORBIDDEN_USER_AGENT', 'Forbidden');
    }

    // 5. Kiểm tra tiền tố Path hợp lệ (Path Whitelisting)
    const isApi = path.startsWith('/api/');
    const isWs = path.startsWith('/ws') || path.startsWith('/socket.io');
    const isHealth = path === '/health';

    if (!isApi && !isWs && !isHealth && path !== '/') {
      return jsonErrorResponse(404, 'ROUTE_NOT_FOUND', 'Route not found');
    }

    const originBase = env.ORIGIN_URL || 'http://localhost:8080';

    // Fail closed (500) if ORIGIN_SECRET_KEY is missing for non-local/prod origin
    if (!env.ORIGIN_SECRET_KEY && env.ALLOW_INSECURE_ORIGIN !== 'true' && !isLocalOrigin(originBase)) {
      return jsonErrorResponse(
        500,
        'MISCONFIGURED_ORIGIN_SECRET',
        'ORIGIN_SECRET_KEY is required when origin shielding is enabled'
      );
    }

    // Health check endpoint tại Edge (kèm kiểm tra kết nối tới Origin)
    if (isHealth) {
      let originStatus = 'DOWN';
      let originHttpStatus: number | null = null;
      try {
        const healthHeaders = new Headers();
        if (env.ORIGIN_SECRET_KEY) {
          healthHeaders.set('X-Origin-Verify', env.ORIGIN_SECRET_KEY);
        }
        const originHealth = await fetch(new URL('/health', originBase).toString(), {
          method: 'GET',
          headers: healthHeaders,
        });
        originHttpStatus = originHealth.status;
        originStatus = originHealth.ok ? 'UP' : 'DEGRADED';
      } catch {
        originStatus = 'UNREACHABLE';
      }
      return new Response(
        JSON.stringify({
          status: 'UP',
          firewall: 'ACTIVE',
          originStatus,
          originHttpStatus,
          timestamp: Date.now(),
        }),
        {
          status: 200,
          headers: {
            'Content-Type': 'application/json',
            'Access-Control-Allow-Origin': '*',
          },
        }
      );
    }

    // 6. Kiểm tra giới hạn kích thước Payload (Content-Length <= 100 KB)
    const contentLength = parseInt(request.headers.get('Content-Length') || '0', 10);
    if (contentLength > 102400) {
      return jsonErrorResponse(413, 'PAYLOAD_TOO_LARGE', 'Kích thước dữ liệu vượt quá 100KB');
    }

    // 7. Bắt buộc Content-Type application/json cho POST API
    if (isApi && method === 'POST') {
      const contentType = request.headers.get('Content-Type') || '';
      if (!contentType.toLowerCase().includes('application/json')) {
        return jsonErrorResponse(415, 'UNSUPPORTED_MEDIA_TYPE', 'Content-Type phải là application/json');
      }
    }

    // 8. Pre-validation JWT Token tại Edge cho các route cần xác thực
    const isProtectedApi =
      path.startsWith('/api/rooms') ||
      path.startsWith('/api/game') ||
      path.startsWith('/api/v1/rooms') ||
      path.startsWith('/api/v1/matches') ||
      path.startsWith('/api/matches') ||
      path === '/api/v1/auth/me' ||
      path === '/api/auth/me' ||
      path === '/api/v1/auth/logout' ||
      path === '/api/auth/logout' ||
      path === '/api/v1/auth/takeover' ||
      path === '/api/auth/takeover' ||
      path === '/api/v1/users/me';
    if (isProtectedApi) {
      const authHeader = request.headers.get('Authorization');
      if (!authHeader || !JWT_FORMAT_REGEX.test(authHeader)) {
        return jsonErrorResponse(401, 'UNAUTHORIZED', 'Token xác thực không hợp lệ hoặc bị thiếu');
      }
    }

    // 9. Xử lý WebSocket Handshake
    if (isWs) {
      const upgradeHeader = request.headers.get('Upgrade');
      if (!upgradeHeader || upgradeHeader.toLowerCase() !== 'websocket') {
        return jsonErrorResponse(426, 'UPGRADE_REQUIRED', 'Expected WebSocket upgrade');
      }
    }

    // 10. Chuyển tiếp Request tới Origin kèm Secret Header (Origin Shielding)
    const originUrl = new URL(path + url.search, originBase);
    const newHeaders = new Headers(request.headers);

    // Xóa Host và header cf-* của hop trước để tránh lỗi định tuyến khi Worker fetch cùng zone
    newHeaders.delete('host');
    for (const key of Array.from(newHeaders.keys())) {
      if (key.toLowerCase().startsWith('cf-')) {
        newHeaders.delete(key);
      }
    }

    if (env.ORIGIN_SECRET_KEY) {
      newHeaders.set('X-Origin-Verify', env.ORIGIN_SECRET_KEY);
    }
    newHeaders.set('X-Forwarded-For', request.headers.get('CF-Connecting-IP') || '');
    newHeaders.set('X-Forwarded-Proto', 'https');

    // WebSocket upgrade phải trả nguyên Response 101 từ fetch để giữ nguyên webSocket tunnel
    if (isWs) {
      return fetch(originUrl.toString(), {
        method: request.method,
        headers: newHeaders,
      });
    }

    try {
      const originResponse = await fetch(originUrl.toString(), {
        method: request.method,
        headers: newHeaders,
        body: request.body,
        redirect: 'manual',
      });

      const ct = (originResponse.headers.get('Content-Type') || '').toLowerCase();
      const isMonopolyJson =
        ct.includes('application/json') || originResponse.headers.get('X-Monopoly-Origin') === '1';

      if (!originResponse.ok && !isMonopolyJson) {
        const edgePayload = JSON.stringify({
          error: 'CLOUDFLARE_EDGE_ERROR',
          upstreamStatus: originResponse.status,
          message: `Kết nối qua Cloudflare tạm thời gián đoạn (mã ${originResponse.status}). Vui lòng thử lại.`,
        });
        return new Response(
          JSON.stringify({
            type: 'ERROR',
            senderId: null,
            roomId: null,
            turnId: 0,
            payload: edgePayload,
          }),
          {
            status: 502,
            headers: {
              'Content-Type': 'application/json; charset=utf-8',
              'Access-Control-Allow-Origin': '*',
              'Access-Control-Expose-Headers': EXPOSE_HEADERS,
              'Cache-Control': 'no-store',
              'X-Edge-Protected-By': 'Cloudflare-Worker-Firewall',
            },
          }
        );
      }

      const responseHeaders = new Headers(originResponse.headers);
      responseHeaders.set('Access-Control-Allow-Origin', '*');
      responseHeaders.set('Access-Control-Expose-Headers', EXPOSE_HEADERS);
      responseHeaders.set('Cache-Control', 'no-store');
      responseHeaders.set('X-Edge-Protected-By', 'Cloudflare-Worker-Firewall');

      return new Response(originResponse.body, {
        status: originResponse.status,
        statusText: originResponse.statusText,
        headers: responseHeaders,
      });
    } catch (err: any) {
      console.error(`[ORIGIN ERROR] Failed to connect to origin: ${err.message}`);
      return jsonErrorResponse(502, 'BAD_GATEWAY', 'Không thể kết nối đến máy chủ game origin');
    }
  },
};

function handleCorsPreflight(request: Request): Response {
  return new Response(null, {
    status: 204,
    headers: {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
      'Access-Control-Allow-Headers': 'Content-Type, Authorization, Accept, X-Requested-With',
      'Access-Control-Expose-Headers': EXPOSE_HEADERS,
      'Access-Control-Max-Age': '86400',
    },
  });
}
