import type { SupabaseClient } from "@supabase/supabase-js";
import type {
  ManualTransactionInput,
  Transaction,
  TransactionCorrectionInput,
  TransactionCorrectionListQuery,
  TransactionBreakdownItem,
  TransactionBreakdownResponse,
  TransactionCorrectionListResponse,
  TransactionFilter,
  TransactionListQuery,
  TransactionListResponse,
  TransactionSource,
  TransactionType,
} from "@costiq/shared";

interface TransactionCategoryRef {
  name: string;
}

interface TransactionRow {
  id: string;
  user_id: string;
  sms_id: string | null;
  amount: string | number;
  currency: string;
  type: TransactionType;
  merchant: string | null;
  category_id: string | null;
  categories: TransactionCategoryRef | null;
  bank: string | null;
  account_last4: string | null;
  payment_method: string | null;
  transaction_at: string;
  reference_id: string | null;
  source: TransactionSource;
  note: string | null;
  is_reimbursement: boolean;
  is_one_time: boolean;
  created_at: string;
  updated_at: string;
  deleted_at: string | null;
}

interface TransactionCorrectionRow {
  id: string;
  transaction_id: string;
  field_name: string;
  old_value: string | null;
  new_value: string | null;
  corrected_at: string;
}

function mapRow(row: TransactionRow): Transaction {
  return {
    id: row.id,
    user_id: row.user_id,
    sms_id: row.sms_id,
    amount: Number(row.amount),
    currency: row.currency,
    type: row.type,
    merchant: row.merchant,
    category_id: row.category_id,
    category_name: row.categories?.name ?? null,
    bank: row.bank,
    account_last4: row.account_last4,
    payment_method: row.payment_method,
    transaction_at: row.transaction_at,
    reference_id: row.reference_id,
    source: row.source,
    note: row.note,
    is_reimbursement: row.is_reimbursement,
    is_one_time: row.is_one_time,
    created_at: row.created_at,
    updated_at: row.updated_at,
    deleted_at: row.deleted_at,
  };
}

// Day after a YYYY-MM-DD date, as YYYY-MM-DD (pure calendar math, no timezone).
function nextDay(date: string): string {
  const [y, m, d] = date.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d + 1)).toISOString().slice(0, 10);
}

interface FilterableQuery {
  gte(column: string, value: string): FilterableQuery;
  lt(column: string, value: string): FilterableQuery;
  eq(column: string, value: string): FilterableQuery;
  ilike(column: string, pattern: string): FilterableQuery;
}

// One place that turns a TransactionFilter into query conditions, used by both
// the list and the breakdown so they can never disagree. Dates are IST days.
// Each builder method returns the same builder, so the cast back to Q is safe.
function applyFilters<Q extends FilterableQuery>(q: Q, f: TransactionFilter): Q {
  let out: FilterableQuery = q;
  if (f.month) {
    const [y, m] = f.month.split("-").map(Number);
    const nextMonth = `${m === 12 ? y + 1 : y}-${String(m === 12 ? 1 : m + 1).padStart(2, "0")}`;
    out = out.gte("transaction_at", `${f.month}-01T00:00:00+05:30`).lt("transaction_at", `${nextMonth}-01T00:00:00+05:30`);
  }
  if (f.from) out = out.gte("transaction_at", `${f.from}T00:00:00+05:30`);
  if (f.to) out = out.lt("transaction_at", `${nextDay(f.to)}T00:00:00+05:30`);
  if (f.type) out = out.eq("type", f.type);
  if (f.category_id) out = out.eq("category_id", f.category_id);
  if (f.bank) out = out.eq("bank", f.bank);
  if (f.source) out = out.eq("source", f.source);
  if (f.merchant) out = out.ilike("merchant", `%${f.merchant}%`);
  if (f.q) out = out.ilike("merchant", `%${f.q}%`);
  return out as Q;
}

export function listTransactions(
  db: SupabaseClient,
  userId: string,
  query: TransactionListQuery
): Promise<TransactionListResponse> {
  const q = applyFilters(
    db
      .from("transactions")
      .select("*, categories(name)", { count: "exact" })
      .eq("user_id", userId)
      .is("deleted_at", null)
      .order("transaction_at", { ascending: false }),
    query
  );

  const from = (query.page - 1) * query.limit;
  const to = from + query.limit - 1;

  return Promise.resolve(q.range(from, to).returns<TransactionRow[]>()).then(({ data, error, count }) => {
      if (error) throw error;
      return {
        transactions: (data ?? []).map(mapRow),
        total: count ?? 0,
        page: query.page,
        limit: query.limit,
      };
    });
}

interface BreakdownRow {
  amount: string | number;
  type: TransactionType;
  merchant: string | null;
  categories: { id: string; name: string } | null;
}

const BREAKDOWN_PAGE = 1000; // PostgREST's default max rows per request
// Typed as plain `string` so the builder doesn't try to parse the select at the
// type level (too deep once threaded through applyFilters); rows are typed via .returns().
const BREAKDOWN_COLUMNS: string = "amount, type, merchant, categories(id, name)";

function fetchBreakdownRows(
  db: SupabaseClient,
  userId: string,
  filter: TransactionFilter,
  offset = 0,
  acc: BreakdownRow[] = []
): Promise<BreakdownRow[]> {
  const q = applyFilters(
    db
      .from("transactions")
      .select(BREAKDOWN_COLUMNS)
      .eq("user_id", userId)
      .is("deleted_at", null)
      .order("transaction_at", { ascending: false }),
    filter
  );
  return Promise.resolve(q.range(offset, offset + BREAKDOWN_PAGE - 1).returns<BreakdownRow[]>()).then(
    ({ data, error }) => {
      if (error) throw error;
      const rows = acc.concat(data ?? []);
      return (data?.length ?? 0) === BREAKDOWN_PAGE
        ? fetchBreakdownRows(db, userId, filter, offset + BREAKDOWN_PAGE, rows)
        : rows;
    }
  );
}

export function getTransactionBreakdown(
  db: SupabaseClient,
  userId: string,
  filter: TransactionFilter
): Promise<TransactionBreakdownResponse> {
  return fetchBreakdownRows(db, userId, filter).then((rows) => {
    const basis: TransactionType = filter.type ?? "debit";
    const sum = (type: TransactionType) =>
      rows.filter((r) => r.type === type).reduce((s, r) => s + Number(r.amount), 0);
    const basisRows = rows.filter((r) => r.type === basis);
    const basisTotal = basisRows.reduce((s, r) => s + Number(r.amount), 0);

    const byCategory = new Map<string, TransactionBreakdownItem>();
    const byMerchant = new Map<string, { amount: number; count: number }>();
    for (const r of basisRows) {
      const name = r.categories?.name ?? "Other";
      const cat = byCategory.get(name) ?? { category_id: r.categories?.id ?? null, category_name: name, amount: 0, count: 0, percent: 0 };
      cat.amount += Number(r.amount);
      cat.count += 1;
      byCategory.set(name, cat);

      if (r.merchant) {
        const m = byMerchant.get(r.merchant) ?? { amount: 0, count: 0 };
        m.amount += Number(r.amount);
        m.count += 1;
        byMerchant.set(r.merchant, m);
      }
    }

    return {
      count: rows.length,
      total_debit: sum("debit"),
      total_credit: sum("credit"),
      basis,
      categories: [...byCategory.values()]
        .map((c) => ({ ...c, percent: basisTotal > 0 ? Math.round((c.amount / basisTotal) * 100) : 0 }))
        .sort((a, b) => b.amount - a.amount),
      top_merchants: [...byMerchant.entries()]
        .map(([merchant, v]) => ({ merchant, ...v }))
        .sort((a, b) => b.amount - a.amount)
        .slice(0, 5),
    };
  });
}

export function createManualTransaction(
  db: SupabaseClient,
  userId: string,
  input: ManualTransactionInput
): Promise<Transaction> {
  return Promise.resolve(
    db
      .from("transactions")
      .insert({
        user_id: userId,
        sms_id: null,
        amount: input.amount,
        currency: input.currency,
        type: input.type,
        merchant: input.merchant ?? null,
        category_id: input.category_id ?? null,
        bank: input.bank ?? null,
        payment_method: input.payment_method ?? null,
        transaction_at: input.transaction_at,
        reference_id: input.reference_id ?? null,
        note: input.note ?? null,
        is_reimbursement: input.is_reimbursement ?? false,
        is_one_time: input.is_one_time ?? false,
        source: "manual",
      })
      .select("*, categories(name)")
      .returns<TransactionRow[]>()
      .single()
  ).then(({ data, error }) => {
    if (error) throw error;
    return mapRow(data);
  });
}

interface TransactionUpdatePayload {
  amount?: number;
  type?: TransactionType;
  merchant?: string | null;
  category_id?: string | null;
  bank?: string | null;
  payment_method?: string | null;
  transaction_at?: string;
  reference_id?: string | null;
  is_reimbursement?: boolean;
  is_one_time?: boolean;
  updated_at?: string;
}

interface CorrectionDraft {
  field_name: string;
  old_value: string | null;
  new_value: string | null;
}

function stringifyValue(value: string | number | boolean | null | undefined): string | null {
  return value === null || value === undefined ? null : String(value);
}

// Unrolled per-field (rather than looped over a keyof union) so each
// assignment stays narrowed to its own concrete type — no `any`/`unknown`
// bridge needed to satisfy TransactionUpdatePayload's heterogeneous fields.
function diffTransactionFields(
  existing: TransactionRow,
  input: TransactionCorrectionInput
): { updates: TransactionUpdatePayload; corrections: CorrectionDraft[] } {
  const updates: TransactionUpdatePayload = {};
  const corrections: CorrectionDraft[] = [];

  if (input.amount !== undefined) {
    const oldValue = Number(existing.amount);
    if (stringifyValue(oldValue) !== stringifyValue(input.amount)) {
      updates.amount = input.amount;
      corrections.push({ field_name: "amount", old_value: stringifyValue(oldValue), new_value: stringifyValue(input.amount) });
    }
  }
  if (input.type !== undefined) {
    if (stringifyValue(existing.type) !== stringifyValue(input.type)) {
      updates.type = input.type;
      corrections.push({ field_name: "type", old_value: stringifyValue(existing.type), new_value: stringifyValue(input.type) });
    }
  }
  if (input.merchant !== undefined) {
    if (stringifyValue(existing.merchant) !== stringifyValue(input.merchant)) {
      updates.merchant = input.merchant ?? null;
      corrections.push({ field_name: "merchant", old_value: stringifyValue(existing.merchant), new_value: stringifyValue(input.merchant) });
    }
  }
  if (input.category_id !== undefined) {
    if (stringifyValue(existing.category_id) !== stringifyValue(input.category_id)) {
      updates.category_id = input.category_id ?? null;
      corrections.push({
        field_name: "category_id",
        old_value: stringifyValue(existing.category_id),
        new_value: stringifyValue(input.category_id),
      });
    }
  }
  if (input.bank !== undefined) {
    if (stringifyValue(existing.bank) !== stringifyValue(input.bank)) {
      updates.bank = input.bank ?? null;
      corrections.push({ field_name: "bank", old_value: stringifyValue(existing.bank), new_value: stringifyValue(input.bank) });
    }
  }
  if (input.payment_method !== undefined) {
    if (stringifyValue(existing.payment_method) !== stringifyValue(input.payment_method)) {
      updates.payment_method = input.payment_method ?? null;
      corrections.push({
        field_name: "payment_method",
        old_value: stringifyValue(existing.payment_method),
        new_value: stringifyValue(input.payment_method),
      });
    }
  }
  if (input.transaction_at !== undefined) {
    if (stringifyValue(existing.transaction_at) !== stringifyValue(input.transaction_at)) {
      updates.transaction_at = input.transaction_at;
      corrections.push({
        field_name: "transaction_at",
        old_value: stringifyValue(existing.transaction_at),
        new_value: stringifyValue(input.transaction_at),
      });
    }
  }
  if (input.reference_id !== undefined) {
    if (stringifyValue(existing.reference_id) !== stringifyValue(input.reference_id)) {
      updates.reference_id = input.reference_id ?? null;
      corrections.push({
        field_name: "reference_id",
        old_value: stringifyValue(existing.reference_id),
        new_value: stringifyValue(input.reference_id),
      });
    }
  }
  if (input.is_reimbursement !== undefined) {
    if (stringifyValue(existing.is_reimbursement) !== stringifyValue(input.is_reimbursement)) {
      updates.is_reimbursement = input.is_reimbursement;
      corrections.push({
        field_name: "is_reimbursement",
        old_value: stringifyValue(existing.is_reimbursement),
        new_value: stringifyValue(input.is_reimbursement),
      });
    }
  }
  if (input.is_one_time !== undefined) {
    if (stringifyValue(existing.is_one_time) !== stringifyValue(input.is_one_time)) {
      updates.is_one_time = input.is_one_time;
      corrections.push({
        field_name: "is_one_time",
        old_value: stringifyValue(existing.is_one_time),
        new_value: stringifyValue(input.is_one_time),
      });
    }
  }

  return { updates, corrections };
}

export function correctTransaction(
  db: SupabaseClient,
  userId: string,
  id: string,
  input: TransactionCorrectionInput
): Promise<Transaction> {
  return Promise.resolve(
    db.from("transactions").select("*").eq("id", id).eq("user_id", userId).returns<TransactionRow[]>().single()
  ).then(({ data: existing, error: fetchError }) => {
    if (fetchError) throw fetchError;

    const { updates, corrections } = diffTransactionFields(existing, input);

    const applyUpdate: Promise<void> =
      Object.keys(updates).length > 0
        ? Promise.resolve(
            db
              .from("transactions")
              .update({ ...updates, updated_at: new Date().toISOString() })
              .eq("id", id)
              .eq("user_id", userId)
          ).then(({ error }) => {
            if (error) throw error;
          })
        : Promise.resolve();

      return applyUpdate
        .then(() =>
          corrections.length > 0
            ? db
                .from("transaction_corrections")
                .insert(corrections.map((c) => ({ ...c, transaction_id: id })))
                .then(({ error }) => {
                  if (error) throw error;
                })
            : Promise.resolve()
        )
        .then(() =>
          db
            .from("transactions")
            .select("*, categories(name)")
            .eq("id", id)
            .eq("user_id", userId)
            .returns<TransactionRow[]>()
            .single()
        )
        .then(({ data: updated, error: refetchError }) => {
          if (refetchError) throw refetchError;
          return mapRow(updated);
        });
    });
}

export function softDeleteTransaction(db: SupabaseClient, userId: string, id: string): Promise<void> {
  return Promise.resolve(
    db.from("transactions").update({ deleted_at: new Date().toISOString() }).eq("id", id).eq("user_id", userId)
  ).then(({ error }) => {
    if (error) throw error;
  });
}

export function getTransaction(db: SupabaseClient, userId: string, id: string): Promise<Transaction | null> {
  return Promise.resolve(
    db
      .from("transactions")
      .select("*, categories(name)")
      .eq("id", id)
      .eq("user_id", userId)
      .returns<TransactionRow[]>()
      .maybeSingle()
  ).then(({ data, error }) => {
    if (error) throw error;
    return data ? mapRow(data) : null;
  });
}

export function getTransactionCorrections(
  db: SupabaseClient,
  transactionId: string,
  query: TransactionCorrectionListQuery
): Promise<TransactionCorrectionListResponse> {
  const from = (query.page - 1) * query.limit;
  const to = from + query.limit - 1;

  return Promise.resolve(
    db
      .from("transaction_corrections")
      .select("*", { count: "exact" })
      .eq("transaction_id", transactionId)
      .order("corrected_at", { ascending: false })
      .range(from, to)
      .returns<TransactionCorrectionRow[]>()
  ).then(({ data, error, count }) => {
    if (error) throw error;
    return { corrections: data ?? [], total: count ?? 0, page: query.page, limit: query.limit };
  });
}
