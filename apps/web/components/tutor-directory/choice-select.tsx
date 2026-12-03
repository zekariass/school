"use client";

import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";

/** Radix Select has no empty value: this stands for "any" / "none". */
const NONE = "_none";

/**
 * A select whose empty choice is an empty string ("any", "none"). Spread a `FormField`'s props onto it so the label
 * and the error belong to the trigger. It has no `name`, so nothing is ever submitted into an address.
 */
export function ChoiceSelect({
  value,
  onChange,
  noneLabel,
  options,
  ...field
}: {
  value: string;
  onChange: (value: string) => void;
  noneLabel: string;
  options: readonly { value: string; label: string }[];
  id?: string;
  "aria-invalid"?: true;
  "aria-describedby"?: string;
}) {
  return (
    <Select value={value || NONE} onValueChange={(next) => onChange(next === NONE ? "" : next)}>
      <SelectTrigger {...field} className="w-full">
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={NONE}>{noneLabel}</SelectItem>
        {options.map((option) => (
          <SelectItem key={option.value} value={option.value}>
            {option.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}
