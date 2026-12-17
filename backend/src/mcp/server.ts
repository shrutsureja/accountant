import { ZodError } from 'zod';
import { ToolInputError, tools, toolList, type ToolContext } from './tools';

/**
 * A stateless MCP server over Streamable HTTP. It answers every POST with a single JSON
 * response (no SSE stream and no session), which the transport allows for servers that
 * only offer tools.
 */

const SUPPORTED_VERSIONS = ['2025-11-25', '2025-06-18', '2025-03-26'];
const SERVER_INFO = { name: 'accountant', title: 'Accountant', version: '1.0.0' };
const INSTRUCTIONS = 'Access to the household expense tracker. All amounts are Indian rupees (INR); every tool returns both integer paise and a formatted value. Start with get_spending_dashboard. '
  + 'Every tool only reads, except add_expense, which records one expense. Use it only when the user asks you to add an expense.';

type JsonRpcRequest = { jsonrpc?: string; id?: string | number | null; method?: unknown; params?: Record<string, unknown> };

const result = (id: JsonRpcRequest['id'], value: unknown) => ({ jsonrpc: '2.0', id, result: value });
const failure = (id: JsonRpcRequest['id'], code: number, message: string) => ({ jsonrpc: '2.0', id: id ?? null, error: { code, message } });

async function handleMessage(message: JsonRpcRequest, ctx: ToolContext) {
  if (!message || typeof message !== 'object' || message.jsonrpc !== '2.0' || typeof message.method !== 'string') {
    return failure(message?.id, -32600, 'Invalid request');
  }
  const isNotification = message.id === undefined;
  if (isNotification) return null;
  const params = message.params ?? {};
  switch (message.method) {
    case 'initialize': {
      const requested = typeof params.protocolVersion === 'string' ? params.protocolVersion : '';
      return result(message.id, {
        protocolVersion: SUPPORTED_VERSIONS.includes(requested) ? requested : SUPPORTED_VERSIONS[0],
        capabilities: { tools: { listChanged: false } },
        serverInfo: SERVER_INFO,
        instructions: INSTRUCTIONS,
      });
    }
    case 'ping':
      return result(message.id, {});
    case 'tools/list':
      return result(message.id, { tools: toolList() });
    case 'tools/call': {
      const tool = tools.find((item) => item.name === params.name);
      if (!tool) return failure(message.id, -32602, `Unknown tool: ${String(params.name)}`);
      try {
        const output = await tool.run(params.arguments ?? {}, ctx);
        return result(message.id, {
          content: [{ type: 'text', text: JSON.stringify(output) }],
          structuredContent: output,
          isError: false,
        });
      } catch (error) {
        const text = error instanceof ZodError
          ? `Invalid arguments: ${error.issues.map((issue) => `${issue.path.join('.') || 'input'} ${issue.message}`).join('; ')}`
          : error instanceof ToolInputError
            ? error.message
            : tool.writes ? 'The expense was not saved. Please try again.' : 'The tool could not read the expense data. Please try again.';
        if (!(error instanceof ZodError) && !(error instanceof ToolInputError)) console.error('mcp_tool_failed', { tool: tool.name, message: (error as Error)?.message });
        return result(message.id, { content: [{ type: 'text', text }], isError: true });
      }
    }
    default:
      return failure(message.id, -32601, `Method not found: ${message.method}`);
  }
}

export async function handleMcpRequest(request: Request, ctx: ToolContext): Promise<Response> {
  if (request.method !== 'POST') {
    return new Response(null, { status: 405, headers: { Allow: 'POST' } });
  }
  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return Response.json(failure(null, -32700, 'Parse error'), { status: 400 });
  }
  if (Array.isArray(body)) {
    const responses = (await Promise.all(body.map((item) => handleMessage(item as JsonRpcRequest, ctx)))).filter(Boolean);
    return responses.length ? Response.json(responses) : new Response(null, { status: 202 });
  }
  const response = await handleMessage(body as JsonRpcRequest, ctx);
  return response ? Response.json(response) : new Response(null, { status: 202 });
}
