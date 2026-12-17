import { OAuthProvider, insufficientScope, type OAuthResourceContext } from '@cloudflare/workers-oauth-provider';
import { app } from './app';
import { MCP_SCOPE } from './mcp/authorize';
import { handleMcpRequest } from './mcp/server';
import { parseUtcOffset } from './mcp/tools';
import type { Bindings } from './types';

type McpProps = { userId: string; displayName: string };

/** The Claude connector: an MCP endpoint behind OAuth. Its tools read, except add_expense. */
const mcpHandler = {
  async fetch(request: Request, env: Bindings, ctx: OAuthResourceContext<McpProps>): Promise<Response> {
    if (!ctx.auth.scope.includes(MCP_SCOPE)) return insufficientScope(ctx.auth, [MCP_SCOPE]);
    // A grant stops working as soon as its household member is removed or their PIN is disabled.
    const user = await env.DB.prepare('SELECT pin_hash FROM users WHERE id=?').bind(ctx.props.userId).first<{ pin_hash: string }>();
    if (!user || !user.pin_hash.startsWith('pbkdf2:')) {
      return Response.json({ error: 'invalid_token' }, { status: 401, headers: { 'WWW-Authenticate': 'Bearer error="invalid_token"' } });
    }
    return handleMcpRequest(request, { db: env.DB, utcOffset: parseUtcOffset(env.HOUSEHOLD_UTC_OFFSET), userId: ctx.props.userId });
  },
};

const providers = new Map<string, OAuthProvider<Bindings>>();
function providerFor(origin: string): OAuthProvider<Bindings> {
  let provider = providers.get(origin);
  if (!provider) {
    provider = new OAuthProvider<Bindings>({
      apiRoute: '/mcp',
      apiHandler: mcpHandler as never,
      defaultHandler: app as never,
      authorizeEndpoint: '/authorize',
      tokenEndpoint: '/oauth/token',
      clientRegistrationEndpoint: '/oauth/register',
      scopesSupported: [MCP_SCOPE],
      requiredScopes: [MCP_SCOPE],
      resourceMetadata: { resource: `${origin}/mcp`, authorization_servers: [origin], resource_name: 'Accountant' },
      accessTokenTTL: 3600,
      refreshTokenTTL: 30 * 24 * 3600,
    });
    providers.set(origin, provider);
  }
  return provider;
}

export default {
  fetch(request: Request, env: Bindings, ctx: ExecutionContext): Promise<Response> {
    const origin = (env.PUBLIC_BASE_URL || new URL(request.url).origin).replace(/\/+$/, '').toLowerCase();
    return providerFor(origin).fetch(request, env, ctx);
  },
} satisfies ExportedHandler<Bindings>;
