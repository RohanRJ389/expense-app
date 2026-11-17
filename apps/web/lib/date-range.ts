export type RangePreset = "all" | "this_month" | "last_month" | "last_30" | "custom";

export const RANGE_PRESETS: { label: string; value: RangePreset }[] = [
  { label: "All time", value: "all" },
  { label: "This month", value: "this_month" },
  { label: "Last month", value: "last_month" },
  { label: "Last 30 days", value: "last_30" },
  { label: "Custom", value: "custom" },
];

// Local calendar date as YYYY-MM-DD (toISOString would shift it to UTC).
function iso(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

// Inclusive from/to dates for a preset. "custom" is resolved by the caller.
export function presetRange(preset: RangePreset, now = new Date()): { from?: string; to?: string } {
  const y = now.getFullYear();
  const m = now.getMonth();
  switch (preset) {
    case "this_month":
      return { from: iso(new Date(y, m, 1)), to: iso(new Date(y, m + 1, 0)) };
    case "last_month":
      return { from: iso(new Date(y, m - 1, 1)), to: iso(new Date(y, m, 0)) };
    case "last_30":
      return { from: iso(new Date(y, now.getMonth(), now.getDate() - 29)), to: iso(now) };
    default:
      return {};
  }
}
