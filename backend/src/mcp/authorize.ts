import { Hono } from 'hono';
import type { Bindings, Variables } from '../types';
import { verifyPin } from '../utils/crypto';
import { checkIpLoginRateLimit, clearWrongPins, isAccountLocked, recordWrongPin } from '../utils/login-rate-limit';

/**
 * The OAuth sign-in and consent page for connecting Claude (or another MCP client).
 * The household member signs in with their username and PIN; the same IP and per-account
 * limits as the app's login apply. The OAuth library keeps the authorization request
 * server-side and binds the form to this browser, so the form carries only a one-time handle.
 */

export const MCP_SCOPE = 'accountant:read';
export const authorizeRoutes = new Hono<{ Bindings: Bindings; Variables: Variables }>();

const escape = (value: string) => value.replace(/[&<>"']/g, (char) => `&#${char.charCodeAt(0)};`);

type PageInput = { handle: string; clientName: string; redirectHost: string; loopback: boolean; username?: string; error?: string };

export function authorizePage(input: PageInput): string {
  const client = escape(input.clientName);
  return `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect ${client} to Accountant</title>
<style>
  :root{color-scheme:light dark;--bg:#f4f6fb;--card:#fff;--text:#0f172a;--muted:#64748b;--line:#e2e8f0;--primary:#2563eb;--danger:#b91c1c}
  @media (prefers-color-scheme:dark){:root{--bg:#0f1218;--card:#1b1f27;--text:#e6e9ef;--muted:#9aa4b2;--line:#2c323d;--primary:#8ab4ff;--danger:#fca5a5}}
  *{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;background:var(--bg);color:var(--text);font:16px/1.45 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;padding:20px}
  main{width:100%;max-width:400px;background:var(--card);border:1px solid var(--line);border-radius:20px;padding:28px}
  h1{font-size:1.3rem;margin:0 0 8px}p{margin:0 0 14px;color:var(--muted);font-size:.95rem}strong{color:var(--text)}
  ul{margin:0 0 18px;padding-left:20px;color:var(--muted);font-size:.95rem}
  label{display:block;font-size:.85rem;font-weight:600;margin:12px 0 6px}
  input{width:100%;padding:12px 14px;border-radius:12px;border:1px solid var(--line);background:transparent;color:inherit;font-size:1rem}
  input:focus{outline:2px solid var(--primary);outline-offset:1px}
  .error{color:var(--danger);font-weight:600}.warn{color:var(--danger)}
  .row{display:flex;gap:10px;margin-top:22px}button{flex:1;padding:12px;border-radius:12px;font-size:1rem;font-weight:600;cursor:pointer;border:1px solid var(--line);background:transparent;color:inherit}
  button.primary{background:var(--primary);border-color:var(--primary);color:#fff}
  @media (prefers-color-scheme:dark){button.primary{color:#0b1a33}}
</style></head>
<body><main>
  <h1>Connect ${client} to Accountant</h1>
  <p><strong>${client}</strong> is asking for read-only access to your household's expenses. Access will be sent to <strong>${escape(input.redirectHost)}</strong>.</p>
  ${input.loopback ? '<p class="warn">This sends access to an app on your computer. Continue only if you just started connecting from it.</p>' : ''}
  <ul><li>See totals, categories and individual expenses</li><li>It cannot add, change or delete anything</li></ul>
  ${input.error ? `<p class="error" role="alert">${escape(input.error)}</p>` : ''}
  <form method="post" autocomplete="off">
    <input type="hidden" name="handle" value="${escape(input.handle)}">
    <input type="hidden" name="client_name" value="${client}">
    <input type="hidden" name="redirect_host" value="${escape(input.redirectHost)}">
    <input type="hidden" name="loopback" value="${input.loopback ? '1' : ''}">
    <label for="username">Username</label>
    <input id="username" name="username" autocapitalize="none" autocomplete="username" value="${escape(input.username ?? '')}" required>
    <label for="pin">PIN</label>
    <input id="pin" name="pin" type="password" inputmode="numeric" autocomplete="current-password" required>
    <div class="row"><button type="submit" name="decision" value="deny" formnovalidate>Deny</button><button class="primary" type="submit" name="decision" value="approve">Allow</button></div>
  </form>
</main></body></html>`;
}

const html = (body: string, status = 200, headers = new Headers()) => {
  headers.set('Content-Type', 'text/html; charset=utf-8');
  headers.set('Cache-Control', 'no-store');
  headers.set('X-Frame-Options', 'DENY');
  headers.set('Content-Security-Policy', "default-src 'none'; style-src 'unsafe-inline'; form-action 'self' https: http://localhost:* http://127.0.0.1:*; frame-ancestors 'none'");
  return new Response(body, { status, headers });
};

const message = (text: string, status = 400) => html(`<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Accountant</title><body style="font:16px system-ui,sans-serif;padding:24px;max-width:420px;margin:auto"><h1 style="font-size:1.2rem">Could not connect</h1><p>${escape(text)}</p><p>Go back to Claude and start connecting again.</p></body>`, status);

/** OAuth library errors, recognised by shape so this module stays testable outside workerd. */
function handleOAuthError(error: unknown): Response {
  const value = error as { name?: string; redirectTo?: string; description?: string };
  if (value?.name === 'AuthorizationError') {
    if (value.redirectTo) return Response.redirect(value.redirectTo, 302);
    return message(value.description || 'This sign-in link is not valid.');
  }
  if (value?.name === 'CimdFetchError') return message('This app could not be verified.');
  throw error;
}

authorizeRoutes.get('/authorize', async (c) => {
  const oauth = c.env.OAUTH_PROVIDER;
  try {
    const request = await oauth.parseAuthRequest(c.req.raw);
    const details = await oauth.describeConsent(request);
    const consent = await oauth.beginConsent(request);
    return html(authorizePage({ handle: consent.handle, clientName: details.clientDomain ? `${details.clientName} (${details.clientDomain})` : details.clientName, redirectHost: details.redirectHost, loopback: details.redirectIsLoopback }), 200, consent.headers);
  } catch (error) {
    return handleOAuthError(error);
  }
});

authorizeRoutes.post('/authorize', async (c) => {
  const oauth = c.env.OAUTH_PROVIDER;
  const form = await c.req.raw.clone().formData();
  const field = (name: string) => String(form.get(name) ?? '');
  const handle = field('handle');
  const page = (error: string, status: number) => html(authorizePage({
    handle, clientName: field('client_name') || 'This app', redirectHost: field('redirect_host'), loopback: field('loopback') === '1', username: field('username'), error,
  }), status);
  try {
    if (field('decision') !== 'approve') {
      const denied = await oauth.denyConsent(c.req.raw, handle);
      return new Response(null, { status: 302, headers: denied.headers });
    }
    const username = field('username').trim();
    const pin = field('pin');
    if (!username || !pin) return page('Enter your username and PIN.', 400);
    const limited = await checkIpLoginRateLimit(c);
    if (limited) return page('Too many sign-in attempts. Please try again later.', 429);
    const user = await c.env.DB.prepare('SELECT id, display_name, pin_hash FROM users WHERE username = ? COLLATE NOCASE').bind(username).first<{ id: string; display_name: string; pin_hash: string }>();
    if (!user?.id || !user.pin_hash) return page('Username or PIN is incorrect.', 401);
    const lockedMessage = 'This account is locked after too many incorrect PINs. Ask Shrut to change your PIN.';
    if (await isAccountLocked(c, user.id)) return page(lockedMessage, 423);
    if (!(await verifyPin(pin, user.pin_hash))) {
      if (await recordWrongPin(c, user.id)) return page(lockedMessage, 423);
      return page('Username or PIN is incorrect.', 401);
    }
    await clearWrongPins(c, user.id);
    const approved = await oauth.approveConsent(c.req.raw, handle, { scope: [MCP_SCOPE] });
    const { redirectTo } = await oauth.completeAuthorization({
      request: approved.request,
      userId: user.id,
      metadata: { displayName: user.display_name },
      scope: [MCP_SCOPE],
      props: { userId: user.id, displayName: user.display_name },
    });
    approved.headers.set('Location', redirectTo);
    return new Response(null, { status: 302, headers: approved.headers });
  } catch (error) {
    return handleOAuthError(error);
  }
});
