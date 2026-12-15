import { z } from 'zod';

/**
 * Read-only tools that the Claude connector exposes. Every figure covers the whole
 * household, the same view the app's Home and Reports screens show.
 *
 * Period bounds are built in the household's local offset in the same string form the
 * Android app stores (`2026-12-01T00:00+05:30`), so totals match the app exactly.
 */

export type ToolContext = { db: D1Database; utcOffset: string; now?: Date };

type ToolDefinition = {
  name: string;
  title: string;
  description: string;
  inputSchema: Record<string, unknown>;
  run: (args: unknown, ctx: ToolContext) => Promise<unknown>;
};

const monthArg = z.string().regex(/^\d{4}-(0[1-9]|1[0-2])$/, 'Use YYYY-MM').optional();
const dateArg = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, 'Use YYYY-MM-DD');
const monthProperty = { type: 'string', pattern: '^\\d{4}-(0[1-9]|1[0-2])$', description: 'Month as YYYY-MM. Defaults to the current month.' };
const CONFIRMED = "t.status='CONFIRMED' AND t.deleted_at IS NULL";

export function parseUtcOffset(value: string | undefined): string {
  return value && /^[+-](0\d|1[0-4]):[0-5]\d$/.test(value) ? value : '+05:30';
}

function offsetMinutes(offset: string): number {
  const sign = offset.startsWith('-') ? -1 : 1;
  const [hours, minutes] = offset.slice(1).split(':').map(Number);
  return sign * ((hours ?? 0) * 60 + (minutes ?? 0));
}

/** The household's local calendar date. */
export function localToday(ctx: ToolContext): string {
  const now = ctx.now ?? new Date();
  return new Date(now.getTime() + offsetMinutes(ctx.utcOffset) * 60_000).toISOString().slice(0, 10);
}

function addDays(date: string, days: number): string {
  const value = new Date(`${date}T00:00:00Z`);
  value.setUTCDate(value.getUTCDate() + days);
  return value.toISOString().slice(0, 10);
}

function shiftMonth(month: string, delta: number): string {
  const [year, monthIndex] = month.split('-').map(Number);
  const value = new Date(Date.UTC(year ?? 1970, (monthIndex ?? 1) - 1 + delta, 1));
  return value.toISOString().slice(0, 7);
}

const at = (date: string, ctx: ToolContext) => `${date}T00:00${ctx.utcOffset}`;

export function monthRange(month: string | undefined, ctx: ToolContext) {
  const value = month ?? localToday(ctx).slice(0, 7);
  return { month: value, from: at(`${value}-01`, ctx), to: at(`${shiftMonth(value, 1)}-01`, ctx) };
}

export function formatRupees(paise: number): string {
  const rupees = paise / 100;
  return new Intl.NumberFormat('en-IN', {
    style: 'currency', currency: 'INR',
    minimumFractionDigits: paise % 100 === 0 ? 0 : 2, maximumFractionDigits: 2,
  }).format(rupees);
}

const money = (paise: number | null | undefined) => {
  const value = Number(paise ?? 0);
  return { paise: value, formatted: formatRupees(value) };
};

async function total(db: D1Database, from: string, to: string) {
  const row = await db.prepare(`SELECT COALESCE(SUM(amount_paise),0) totalPaise, COUNT(*) count FROM transactions t WHERE ${CONFIRMED} AND t.occurred_at>=? AND t.occurred_at<?`)
    .bind(from, to).first<{ totalPaise: number; count: number }>();
  return { totalPaise: Number(row?.totalPaise ?? 0), count: Number(row?.count ?? 0) };
}

async function categoryTotals(db: D1Database, from: string, to: string) {
  const rows = await db.prepare(`SELECT COALESCE(c.name,'Not categorized') name, SUM(t.amount_paise) totalPaise, COUNT(*) count
    FROM transactions t LEFT JOIN categories c ON c.id=t.category_id
    WHERE ${CONFIRMED} AND t.occurred_at>=? AND t.occurred_at<?
    GROUP BY COALESCE(c.id,'uncategorized'), COALESCE(c.name,'Not categorized') ORDER BY totalPaise DESC`)
    .bind(from, to).all<{ name: string; totalPaise: number; count: number }>();
  return rows.results ?? [];
}

const getDashboard: ToolDefinition = {
  name: 'get_spending_dashboard',
  title: 'Spending dashboard',
  description: 'Household spending at a glance for one month: total spent, number of expenses, change from last month, today and this week (current month only), expenses waiting for review, top categories and spend per family member. Amounts are Indian rupees. Use this first for widgets and summaries.',
  inputSchema: { type: 'object', properties: { month: monthProperty }, additionalProperties: false },
  async run(args, ctx) {
    const { month } = z.object({ month: monthArg }).parse(args ?? {});
    const range = monthRange(month, ctx);
    const previous = monthRange(shiftMonth(range.month, -1), ctx);
    const today = localToday(ctx);
    const isCurrent = range.month === today.slice(0, 7);
    const dayOfWeek = (new Date(`${today}T00:00:00Z`).getUTCDay() + 6) % 7; // Monday = 0
    const weekStart = addDays(today, -dayOfWeek);
    const [current, prior, categories, members, review, todayTotal, weekTotal] = await Promise.all([
      total(ctx.db, range.from, range.to),
      total(ctx.db, previous.from, previous.to),
      categoryTotals(ctx.db, range.from, range.to),
      ctx.db.prepare(`SELECT u.display_name name, COALESCE(SUM(t.amount_paise),0) totalPaise FROM users u
        LEFT JOIN transactions t ON t.paid_by_user_id=u.id AND ${CONFIRMED} AND t.occurred_at>=? AND t.occurred_at<?
        GROUP BY u.id, u.display_name ORDER BY totalPaise DESC, u.display_name`).bind(range.from, range.to).all<{ name: string; totalPaise: number }>(),
      ctx.db.prepare("SELECT COUNT(*) count FROM transactions WHERE status='DETECTED' AND deleted_at IS NULL").first<{ count: number }>(),
      isCurrent ? total(ctx.db, at(today, ctx), at(addDays(today, 1), ctx)) : null,
      isCurrent ? total(ctx.db, at(weekStart, ctx), at(addDays(weekStart, 7), ctx)) : null,
    ]);
    const percentChange = prior.totalPaise ? Math.round(((current.totalPaise - prior.totalPaise) / prior.totalPaise) * 1000) / 10 : null;
    return {
      month: range.month,
      currency: 'INR',
      total: money(current.totalPaise),
      expenseCount: current.count,
      previousMonth: { month: previous.month, total: money(prior.totalPaise) },
      percentChangeFromPreviousMonth: percentChange,
      today: todayTotal ? { date: today, total: money(todayTotal.totalPaise), expenseCount: todayTotal.count } : null,
      thisWeek: weekTotal ? { from: weekStart, total: money(weekTotal.totalPaise), expenseCount: weekTotal.count } : null,
      needsReviewCount: Number(review?.count ?? 0),
      topCategories: categories.slice(0, 5).map((row) => ({ name: row.name, total: money(row.totalPaise), expenseCount: Number(row.count) })),
      members: (members.results ?? []).map((row) => ({ name: row.name, total: money(row.totalPaise) })),
    };
  },
};

const getCategories: ToolDefinition = {
  name: 'get_category_breakdown',
  title: 'Spending by category',
  description: 'Every category with its total spend, expense count and share of the month, largest first. Amounts are Indian rupees.',
  inputSchema: { type: 'object', properties: { month: monthProperty }, additionalProperties: false },
  async run(args, ctx) {
    const { month } = z.object({ month: monthArg }).parse(args ?? {});
    const range = monthRange(month, ctx);
    const rows = await categoryTotals(ctx.db, range.from, range.to);
    const sum = rows.reduce((acc, row) => acc + Number(row.totalPaise), 0);
    return {
      month: range.month,
      total: money(sum),
      categories: rows.map((row) => ({
        name: row.name, total: money(row.totalPaise), expenseCount: Number(row.count),
        sharePercent: sum ? Math.round((Number(row.totalPaise) / sum) * 1000) / 10 : 0,
      })),
    };
  },
};

const getDaily: ToolDefinition = {
  name: 'get_daily_totals',
  title: 'Daily spending',
  description: 'Total spend for each day of a month that had expenses, in date order. Good for charts and streaks. Amounts are Indian rupees.',
  inputSchema: { type: 'object', properties: { month: monthProperty }, additionalProperties: false },
  async run(args, ctx) {
    const { month } = z.object({ month: monthArg }).parse(args ?? {});
    const range = monthRange(month, ctx);
    const rows = await ctx.db.prepare(`SELECT substr(t.occurred_at,1,10) day, SUM(t.amount_paise) totalPaise, COUNT(*) count FROM transactions t
      WHERE ${CONFIRMED} AND t.occurred_at>=? AND t.occurred_at<? GROUP BY day ORDER BY day`)
      .bind(range.from, range.to).all<{ day: string; totalPaise: number; count: number }>();
    return { month: range.month, days: (rows.results ?? []).map((row) => ({ date: row.day, total: money(row.totalPaise), expenseCount: Number(row.count) })) };
  },
};

const listTransactionsInput = z.object({
  from: dateArg.optional(),
  to: dateArg.optional(),
  search: z.string().trim().max(80).optional(),
  category: z.string().trim().max(80).optional(),
  member: z.string().trim().max(80).optional(),
  status: z.enum(['CONFIRMED', 'DETECTED', 'IGNORED']).default('CONFIRMED'),
  limit: z.number().int().min(1).max(100).default(20),
});

const listTransactions: ToolDefinition = {
  name: 'list_transactions',
  title: 'List expenses',
  description: 'Individual expenses, newest first. Filter by date range (inclusive, YYYY-MM-DD), merchant or note text, category name, family member name, or status (CONFIRMED by default; DETECTED means waiting for review). Amounts are Indian rupees.',
  inputSchema: {
    type: 'object',
    properties: {
      from: { type: 'string', pattern: '^\\d{4}-\\d{2}-\\d{2}$', description: 'First date to include, YYYY-MM-DD.' },
      to: { type: 'string', pattern: '^\\d{4}-\\d{2}-\\d{2}$', description: 'Last date to include, YYYY-MM-DD.' },
      search: { type: 'string', maxLength: 80, description: 'Text to match in the merchant or note.' },
      category: { type: 'string', maxLength: 80, description: 'Category name, as list_categories returns it.' },
      member: { type: 'string', maxLength: 80, description: 'Name of the family member who paid.' },
      status: { type: 'string', enum: ['CONFIRMED', 'DETECTED', 'IGNORED'], default: 'CONFIRMED' },
      limit: { type: 'integer', minimum: 1, maximum: 100, default: 20 },
    },
    additionalProperties: false,
  },
  async run(args, ctx) {
    const input = listTransactionsInput.parse(args ?? {});
    const where = ['t.status=?', 't.deleted_at IS NULL'];
    const binds: unknown[] = [input.status];
    if (input.from) { where.push('t.occurred_at>=?'); binds.push(at(input.from, ctx)); }
    if (input.to) { where.push('t.occurred_at<?'); binds.push(at(addDays(input.to, 1), ctx)); }
    if (input.search) { where.push("(t.merchant LIKE ? ESCAPE '\\' OR t.note LIKE ? ESCAPE '\\')"); const like = `%${input.search.replace(/[\\%_]/g, '\\$&')}%`; binds.push(like, like); }
    if (input.category) { where.push('c.name=? COLLATE NOCASE'); binds.push(input.category); }
    if (input.member) { where.push('(u.display_name=? COLLATE NOCASE OR u.username=? COLLATE NOCASE)'); binds.push(input.member, input.member); }
    const rows = await ctx.db.prepare(`SELECT t.id, t.amount_paise amountPaise, t.occurred_at occurredAt, t.merchant, t.note, t.payment_method paymentMethod,
        t.source, t.status, COALESCE(c.name,'Not categorized') category, u.display_name paidBy, a.name account
      FROM transactions t LEFT JOIN categories c ON c.id=t.category_id LEFT JOIN users u ON u.id=t.paid_by_user_id LEFT JOIN accounts a ON a.id=t.account_id
      WHERE ${where.join(' AND ')} ORDER BY t.occurred_at DESC LIMIT ?`)
      .bind(...binds, input.limit).all<Record<string, string | number | null>>();
    return {
      status: input.status,
      transactions: (rows.results ?? []).map((row) => ({
        id: row.id, occurredAt: row.occurredAt, amount: money(Number(row.amountPaise)), merchant: row.merchant, note: row.note,
        category: row.category, paidBy: row.paidBy, paymentMethod: row.paymentMethod, account: row.account, source: row.source,
      })),
    };
  },
};

const listCategories: ToolDefinition = {
  name: 'list_categories',
  title: 'List categories',
  description: 'The household\'s active expense categories and family members, for use as filters in other tools.',
  inputSchema: { type: 'object', properties: {}, additionalProperties: false },
  async run(_args, ctx) {
    const [categories, members] = await Promise.all([
      ctx.db.prepare('SELECT name FROM categories WHERE deleted_at IS NULL AND active=1 ORDER BY name').all<{ name: string }>(),
      ctx.db.prepare('SELECT display_name name FROM users ORDER BY display_name').all<{ name: string }>(),
    ]);
    return { categories: (categories.results ?? []).map((row) => row.name), members: (members.results ?? []).map((row) => row.name) };
  },
};

export const tools: ToolDefinition[] = [getDashboard, getCategories, getDaily, listTransactions, listCategories];

export const toolList = () => tools.map(({ name, title, description, inputSchema }) => ({
  name, title, description, inputSchema, annotations: { readOnlyHint: true, openWorldHint: false },
}));
