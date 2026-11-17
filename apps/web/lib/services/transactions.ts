import type {
  ManualTransactionInput,
  Transaction,
  TransactionBreakdownResponse,
  TransactionCorrectionInput,
  TransactionCorrectionListResponse,
  TransactionFilter,
  TransactionListQuery,
  TransactionListResponse,
} from "@costiq/shared";
import type { ApiClient } from "@/lib/api";

export const TRANSACTIONS_PATH = "/api/transactions";

const FILTER_KEYS = ["month", "from", "to", "type", "category_id", "bank", "merchant", "source", "q"] as const;

function filterParams(filter: Partial<TransactionFilter>): URLSearchParams {
  const params = new URLSearchParams();
  for (const key of FILTER_KEYS) {
    const value = filter[key];
    if (value) params.set(key, value);
  }
  return params;
}

export function transactionsKey(query: Partial<TransactionListQuery> = {}): string {
  const params = filterParams(query);
  if (query.page) params.set("page", String(query.page));
  if (query.limit) params.set("limit", String(query.limit));
  const qs = params.toString();
  return qs ? `${TRANSACTIONS_PATH}?${qs}` : TRANSACTIONS_PATH;
}

export function transactionBreakdownKey(filter: Partial<TransactionFilter> = {}): string {
  const qs = filterParams(filter).toString();
  return qs ? `${TRANSACTIONS_PATH}/breakdown?${qs}` : `${TRANSACTIONS_PATH}/breakdown`;
}

export function getTransactionBreakdown(
  api: ApiClient,
  filter: Partial<TransactionFilter> = {}
): Promise<TransactionBreakdownResponse> {
  return api.get<TransactionBreakdownResponse>(transactionBreakdownKey(filter));
}

export function transactionKey(id: string): string {
  return `${TRANSACTIONS_PATH}/${id}`;
}

export function transactionCorrectionsKey(id: string): string {
  return `${TRANSACTIONS_PATH}/${id}/corrections`;
}

export function listTransactions(
  api: ApiClient,
  query: Partial<TransactionListQuery> = {}
): Promise<TransactionListResponse> {
  return api.get<TransactionListResponse>(transactionsKey(query));
}

export function getTransaction(api: ApiClient, id: string): Promise<Transaction> {
  return api.get<Transaction>(transactionKey(id));
}

export function getTransactionCorrections(api: ApiClient, id: string): Promise<TransactionCorrectionListResponse> {
  return api.get<TransactionCorrectionListResponse>(transactionCorrectionsKey(id));
}

export function createManualTransaction(api: ApiClient, input: ManualTransactionInput): Promise<Transaction> {
  return api.post<Transaction>(`${TRANSACTIONS_PATH}/manual`, input);
}

export function correctTransaction(
  api: ApiClient,
  id: string,
  input: TransactionCorrectionInput
): Promise<Transaction> {
  return api.patch<Transaction>(transactionKey(id), input);
}

export function deleteTransaction(api: ApiClient, id: string): Promise<null> {
  return api.del<null>(transactionKey(id));
}
