import { describe, expect, it } from 'vitest';
// @ts-expect-error Node types are not installed; tests run on Node.
import { readFileSync } from 'node:fs';
import { handleMcpRequest } from '../src/mcp/server';
import { authorizePage } from '../src/mcp/authorize';
import { formatRupees, monthRange, parseUtcOffset, type ToolContext } from '../src/mcp/tools';
// @ts-expect-error Runtime Node 22 supports SQLite; installed types predate the experimental module.
import { DatabaseSync } from 'node:sqlite';

function fakeD1() {
  const sql = new DatabaseSync(':memory:');
  sql.exec(readFileSync(new URL('../migrations/0001_initial.sql', import.meta.url), 'utf8'));
  sql.exec(`INSERT INTO users VALUES ('u1','shrut','Shrut','pbkdf2:x','S','2026-01-01','2026-01-01'),('u2','alpa','Alpa','pbkdf2:x','A','2026-01-01','2026-01-01');
    INSERT INTO categories (id,name,created_at,updated_at) VALUES ('food','Food','2026-01-01','2026-01-01'),('fuel','Fuel','2026-01-01','2026-01-01');`);
  let n = 0;
  const add = (amount: number, at: string, user: string, category: string | null, status = 'CONFIRMED', merchant = 'Shop') => sql.prepare(`INSERT INTO transactions
    (id,amount_paise,category_id,paid_by_user_id,payment_method,merchant,occurred_at,source,status,created_by_user_id,updated_by_user_id,created_at,updated_at)
    VALUES (?,?,?,?,'UPI',?,?,'MANUAL',?,?,?,'x','x')`).run(`t${++n}`, amount, category, user, merchant, at, status, user, user);
  add(25_000, '2026-12-15T09:00:00.000+05:30', 'u1', 'food', 'CONFIRMED', 'Big Bazaar');
  add(10_050, '2026-12-14T20:00:00.000+05:30', 'u2', 'fuel');
  add(5_000, '2026-12-01T00:10:00.000+05:30', 'u1', null);
  add(99_900, '2026-11-30T23:50:00.000+05:30', 'u1', 'food'); // previous month in IST
  add(7_000, '2026-12-15T10:00:00.000+05:30', 'u2', 'food', 'DETECTED');
  const db = {
    prepare(query: string) {
      let args: Array<string | number | null> = [];
      const bound = {
        bind(...values: Array<string | number | null>) { args = values; return bound; },
        async first() { return sql.prepare(query).get(...args) ?? null; },
        async all() { return { results: sql.prepare(query).all(...args) }; },
      };
      return bound;
    },
  };
  // 2026-12-15 12:00 IST
  return { db: db as unknown as D1Database, utcOffset: '+05:30', now: new Date('2026-12-15T06:30:00Z') } satisfies ToolContext;
}

const rpc = (ctx: ToolContext, body: unknown) => handleMcpRequest(new Request('https://x/mcp', { method: 'POST', body: JSON.stringify(body) }), ctx);
async function call(ctx: ToolContext, name: string, args: Record<string, unknown> = {}) {
  const response = await rpc(ctx, { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } });
  return ((await response.json()) as { result: { structuredContent: any; isError: boolean; content: Array<{ text: string }> } }).result;
}

describe('connector periods', () => {
  it('builds month bounds in the household offset, like the app', () => {
    const ctx = fakeD1();
    expect(monthRange('2026-12', ctx)).toEqual({ month: '2026-12', from: '2026-12-01T00:00+05:30', to: '2027-01-01T00:00+05:30' });
    expect(monthRange(undefined, { ...ctx, now: new Date('2026-11-30T19:00:00Z') }).month).toBe('2026-12'); // 00:30 IST on 1 Dec
    expect(parseUtcOffset('garbage')).toBe('+05:30');
    expect(formatRupees(10_050)).toBe('₹100.50');
  });
});

describe('MCP server', () => {
  it('negotiates the protocol and lists read-only tools', async () => {
    const ctx = fakeD1();
    const init = await (await rpc(ctx, { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 't', version: '1' } } })).json() as any;
    expect(init.result.protocolVersion).toBe('2025-06-18');
    expect(init.result.capabilities.tools).toBeDefined();
    expect((await rpc(ctx, { jsonrpc: '2.0', method: 'notifications/initialized' })).status).toBe(202);
    const list = await (await rpc(ctx, { jsonrpc: '2.0', id: 2, method: 'tools/list' })).json() as any;
    expect(list.result.tools.map((tool: { name: string }) => tool.name)).toContain('get_spending_dashboard');
    expect(list.result.tools.every((tool: any) => tool.annotations.readOnlyHint)).toBe(true);
    const unknown = await (await rpc(ctx, { jsonrpc: '2.0', id: 3, method: 'resources/list' })).json() as any;
    expect(unknown.error.code).toBe(-32601);
    expect((await handleMcpRequest(new Request('https://x/mcp'), ctx)).status).toBe(405);
  });

  it('summarizes the month with today, week, review count and members', async () => {
    const result = await call(fakeD1(), 'get_spending_dashboard');
    const data = result.structuredContent;
    expect(data.month).toBe('2026-12');
    expect(data.total.paise).toBe(40_050);
    expect(data.expenseCount).toBe(3);
    expect(data.previousMonth.total.paise).toBe(99_900);
    expect(data.today.total.paise).toBe(25_000);
    expect(data.thisWeek.total.paise).toBe(35_050); // Mon 14 Dec onward
    expect(data.needsReviewCount).toBe(1);
    expect(data.topCategories[0]).toMatchObject({ name: 'Food', total: { paise: 25_000, formatted: '₹250' } });
    expect(data.members.map((member: { name: string }) => member.name)).toEqual(['Shrut', 'Alpa']);
    expect(JSON.parse(result.content[0]!.text)).toEqual(data);
  });

  it('filters transactions and rejects bad arguments without throwing', async () => {
    const ctx = fakeD1();
    const food = await call(ctx, 'list_transactions', { category: 'food', from: '2026-12-01', to: '2026-12-31' });
    expect(food.structuredContent.transactions).toHaveLength(1);
    expect(food.structuredContent.transactions[0]).toMatchObject({ merchant: 'Big Bazaar', paidBy: 'Shrut' });
    expect(food.structuredContent.transactions[0]).not.toHaveProperty('fingerprint');
    const review = await call(ctx, 'list_transactions', { status: 'DETECTED' });
    expect(review.structuredContent.transactions).toHaveLength(1);
    const wildcard = await call(ctx, 'list_transactions', { search: '%' });
    expect(wildcard.structuredContent.transactions).toHaveLength(0);
    const bad = await call(ctx, 'get_category_breakdown', { month: '2026-13' });
    expect(bad.isError).toBe(true);
    expect(bad.content[0]!.text).toContain('Invalid arguments');
  });

  it('breaks down categories and days', async () => {
    const ctx = fakeD1();
    const categories = (await call(ctx, 'get_category_breakdown', { month: '2026-12' })).structuredContent;
    expect(categories.categories.map((row: { name: string }) => row.name)).toEqual(['Food', 'Fuel', 'Not categorized']);
    const days = (await call(ctx, 'get_daily_totals', { month: '2026-12' })).structuredContent;
    expect(days.days.map((row: { date: string }) => row.date)).toEqual(['2026-12-01', '2026-12-14', '2026-12-15']);
  });
});

describe('authorize page', () => {
  it('escapes everything the client chose', () => {
    const page = authorizePage({ handle: 'h"1', clientName: '<script>alert(1)</script>', redirectHost: 'claude.ai', loopback: false });
    expect(page).not.toContain('<script>alert');
    expect(page).toContain('&#60;script&#62;');
    expect(page).toContain('value="h&#34;1"');
  });
});
