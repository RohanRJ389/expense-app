"use client";

import { Suspense, useState } from "react";
import { useSearchParams } from "next/navigation";
import { Search, X } from "lucide-react";
import type { TransactionFilter, TransactionSource, TransactionType } from "@costiq/shared";
import { useTransactions } from "@/hooks/useTransactions";
import { useCategories } from "@/hooks/useCategories";
import { SegmentedTabs } from "@/components/ui/SegmentedTabs";
import { Pagination } from "@/components/ui/Pagination";
import { Loading, EmptyState } from "@/components/ui/Loading";
import { TransactionRow } from "@/components/expenses/TransactionRow";
import { RANGE_PRESETS, presetRange, type RangePreset } from "@/lib/date-range";

const SOURCE_TABS: { label: string; value: TransactionSource | "all" }[] = [
  { label: "All", value: "all" },
  { label: "From messages", value: "sms" },
  { label: "By hand", value: "manual" },
];

const TYPE_TABS: { label: string; value: TransactionType | "all" }[] = [
  { label: "All", value: "all" },
  { label: "Money out", value: "debit" },
  { label: "Money in", value: "credit" },
];

const LIMIT = 8;

const CONTROL = "border border-border rounded-lg bg-surface-raised px-3 py-2.5 text-xs text-ink outline-none";

export default function ExpensesPage() {
  return (
    <Suspense fallback={<Loading fullPage />}>
      <ExpensesPageContent />
    </Suspense>
  );
}

function ExpensesPageContent() {
  const searchParams = useSearchParams();
  const [source, setSource] = useState<TransactionSource | "all">("all");
  const [type, setType] = useState<TransactionType | "all">("all");
  const [preset, setPreset] = useState<RangePreset>("all");
  const [customFrom, setCustomFrom] = useState("");
  const [customTo, setCustomTo] = useState("");
  const [categoryId, setCategoryId] = useState("");
  const [q, setQ] = useState(() => searchParams.get("q") ?? "");
  const [page, setPage] = useState(1);

  const urlQuery = searchParams.get("q") ?? "";
  const [prevUrlQuery, setPrevUrlQuery] = useState(urlQuery);
  if (urlQuery !== prevUrlQuery) {
    setPrevUrlQuery(urlQuery);
    setQ(urlQuery);
    setPage(1);
  }

  const { categories } = useCategories();

  const range = preset === "custom" ? { from: customFrom || undefined, to: customTo || undefined } : presetRange(preset);
  const filter: TransactionFilter = {
    ...range,
    type: type === "all" ? undefined : type,
    source: source === "all" ? undefined : source,
    category_id: categoryId || undefined,
    q: q || undefined,
  };

  const { transactions, total, limit, isLoading } = useTransactions({ ...filter, page, limit: LIMIT });

  const hasFilters = type !== "all" || source !== "all" || preset !== "all" || categoryId !== "" || q !== "";

  // Any filter change goes back to page 1, so the user never lands on a page
  // that no longer exists for the narrower result set.
  function change<T>(set: (value: T) => void) {
    return (value: T) => {
      set(value);
      setPage(1);
    };
  }

  function clearFilters() {
    setType("all");
    setSource("all");
    setPreset("all");
    setCustomFrom("");
    setCustomTo("");
    setCategoryId("");
    setQ("");
    setPage(1);
  }

  return (
    <div className="flex flex-col gap-4.5">
      <div className="flex flex-col gap-1">
        <h1 className="text-[1.5rem] md:text-[1.875rem] font-medium tracking-tight">Expenses</h1>
      </div>

      <div className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-3">
          <SegmentedTabs options={TYPE_TABS} value={type} onChange={change(setType)} />
          <SegmentedTabs options={RANGE_PRESETS} value={preset} onChange={change(setPreset)} />
          {preset === "custom" && (
            <div className="flex items-center gap-2 text-xs text-ink-3">
              <input
                type="date"
                aria-label="From date"
                value={customFrom}
                max={customTo || undefined}
                onChange={(e) => change(setCustomFrom)(e.target.value)}
                className={CONTROL}
              />
              <span>to</span>
              <input
                type="date"
                aria-label="To date"
                value={customTo}
                min={customFrom || undefined}
                onChange={(e) => change(setCustomTo)(e.target.value)}
                className={CONTROL}
              />
            </div>
          )}
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <div className="flex items-center gap-2 border border-border rounded-full bg-surface-raised px-3.5 py-2 w-full sm:w-auto">
            <Search size={14} className="text-ink-4 shrink-0" />
            <input
              value={q}
              onChange={(e) => change(setQ)(e.target.value)}
              placeholder="Search merchant"
              className="bg-transparent outline-none text-xs text-ink w-full sm:w-44"
            />
          </div>
          <select
            aria-label="Category"
            value={categoryId}
            onChange={(e) => change(setCategoryId)(e.target.value)}
            className={CONTROL}
          >
            <option value="">All categories</option>
            {categories.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
          <SegmentedTabs options={SOURCE_TABS} value={source} onChange={change(setSource)} />
          {hasFilters && (
            <button
              onClick={clearFilters}
              className="inline-flex items-center gap-1 text-xs text-ink-3 hover:text-ink cursor-pointer"
            >
              <X size={13} />
              Clear filters
            </button>
          )}
        </div>
      </div>

      <div className="flex flex-col bg-surface-raised border border-border-2 rounded-xl overflow-hidden">
        <div className="hidden md:grid grid-cols-[112px_1fr_140px_160px_84px_130px] items-center gap-4.5 px-5 py-3.5 bg-[#EEF6F8] border-b border-border-2 text-[0.625rem] font-semibold uppercase tracking-wider text-ink-4">
          <span>Date</span>
          <span>Merchant</span>
          <span>Category</span>
          <span>Paid with</span>
          <span>Source</span>
          <span className="text-right">Amount</span>
        </div>

        {isLoading && (
          <div className="px-5 py-8">
            <Loading />
          </div>
        )}
        {!isLoading && transactions.length === 0 && (
          <div className="p-5">
            <EmptyState label="No expenses match these filters." />
          </div>
        )}

        {transactions.map((t) => (
          <TransactionRow key={t.id} transaction={t} />
        ))}

        <Pagination page={page} limit={limit} total={total} onPageChange={setPage} />
      </div>
    </div>
  );
}
