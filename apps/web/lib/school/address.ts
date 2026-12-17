/**
 * The school address form (`GET/PUT /schools/{id}/address`), pure. Which levels exist and what they are called comes from the API
 * (the country's data); a level with areas to choose from is a list, a level without is a text field.
 */

/** Edited only through the address section, so the general settings list leaves them out. */
export const ADDRESS_SETTING_KEYS: readonly string[] = [
  "reportcards.contact_phone",
  "reportcards.contact_po_box",
  "reportcards.contact_fax",
];

export const AREA_NAME_MAX = 80;
export const CONTACT_MAX = 40;

export interface AddressLevel {
  level: number;
  label: string;
  required: boolean;
  areaId?: string | null;
  name?: string | null;
}

export interface AddressData {
  levels: readonly AddressLevel[];
  phone?: string | null;
  poBox?: string | null;
  fax?: string | null;
}

export interface LevelValue {
  areaId: string | null;
  name: string;
}

export interface AddressForm {
  levels: Record<number, LevelValue>;
  phone: string;
  poBox: string;
  fax: string;
}

export function toAddressForm(address: AddressData): AddressForm {
  return {
    levels: Object.fromEntries(address.levels.map((l) => [l.level, { areaId: l.areaId ?? null, name: l.name ?? "" }])),
    phone: address.phone ?? "",
    poBox: address.poBox ?? "",
    fax: address.fax ?? "",
  };
}

/** Changes one level. What was chosen or typed below it belonged to the old value, so it is cleared. */
export function withLevel(form: AddressForm, level: number, value: LevelValue): AddressForm {
  const levels: Record<number, LevelValue> = {};
  for (const [key, current] of Object.entries(form.levels)) {
    const n = Number(key);
    const parentChanged = form.levels[level]?.areaId !== value.areaId;
    levels[n] = n === level ? value : n > level && parentChanged ? { areaId: null, name: "" } : current;
  }
  return { ...form, levels };
}

export interface AddressRequest {
  levels: { level: number; areaId?: string; name?: string }[];
  phone?: string;
  poBox?: string;
  fax?: string;
}

export function toAddressRequest(form: AddressForm): AddressRequest {
  return {
    levels: Object.entries(form.levels).flatMap(([key, value]): AddressRequest["levels"] => {
      const level = Number(key);
      if (value.areaId) return [{ level, areaId: value.areaId }];
      const name = value.name.trim();
      return name ? [{ level, name }] : [];
    }),
    phone: form.phone.trim() || undefined,
    poBox: form.poBox.trim() || undefined,
    fax: form.fax.trim() || undefined,
  };
}

export function isDirty(form: AddressForm, address: AddressData): boolean {
  return JSON.stringify(toAddressRequest(form)) !== JSON.stringify(toAddressRequest(toAddressForm(address)));
}

/** The area of a level is looked up under the area chosen one level up; null when there is nothing to look under. */
export function parentFor(form: AddressForm, level: number): { enabled: boolean; parent: string | undefined } {
  if (level === 1) return { enabled: true, parent: undefined };
  const parent = form.levels[level - 1]?.areaId ?? undefined;
  return { enabled: parent !== undefined, parent };
}

export function areaName(nameI18n: Record<string, string>, locale: string): string {
  return nameI18n[locale] ?? nameI18n.en ?? Object.values(nameI18n)[0] ?? "";
}
