/** Joins setting definitions (what can be set, and where) with a school's effective values. */

export interface DefinitionLike {
  key: string;
  module: string;
  description?: string | null;
  valueSchema: unknown;
  defaultValue: unknown;
  allowedScopes: readonly string[];
}

export interface EffectiveLike {
  key: string;
  value: unknown;
  source: string;
}

export interface SchoolSetting {
  key: string;
  module: string;
  description?: string | null;
  valueSchema: unknown;
  defaultValue: unknown;
  /** The effective value for the school. */
  value: unknown;
  /** Where the effective value comes from: SCHOOL, ORGANIZATION, COUNTRY, PLATFORM or DEFAULT. */
  source: string;
}

export interface SettingGroup {
  module: string;
  settings: SchoolSetting[];
}

/**
 * The settings a school may change (their definition allows the SCHOOL level), with the
 * effective value, grouped by module. Modules and keys are sorted so the page is stable.
 */
export function groupSettings(
  definitions: readonly DefinitionLike[],
  effective: readonly EffectiveLike[],
): SettingGroup[] {
  const byKey = new Map(effective.map((e) => [e.key, e]));
  const groups = new Map<string, SchoolSetting[]>();
  for (const d of definitions) {
    if (!d.allowedScopes.includes("SCHOOL")) continue;
    const e = byKey.get(d.key);
    const setting: SchoolSetting = {
      key: d.key,
      module: d.module,
      description: d.description,
      valueSchema: d.valueSchema,
      defaultValue: d.defaultValue,
      value: e ? e.value : d.defaultValue,
      source: e ? e.source : "DEFAULT",
    };
    const list = groups.get(d.module) ?? [];
    list.push(setting);
    groups.set(d.module, list);
  }
  return [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([module, settings]) => ({ module, settings: settings.sort((x, y) => x.key.localeCompare(y.key)) }));
}

export interface SettingFilter {
  /** Free text: matches the title, the key and the description (case-insensitive). */
  query: string;
  /** Only the settings the school has set itself. */
  ownOnly: boolean;
}

/** The text of a setting as the page shows it (localized where the module has texts). */
export interface SettingTexts {
  title: string | null;
  description: string | null;
}

/** True when a setting passes the page's search and "set for my school" filters. */
export function matchesSetting(setting: SchoolSetting, texts: SettingTexts, filter: SettingFilter): boolean {
  if (filter.ownOnly && setting.source !== "SCHOOL") return false;
  const q = filter.query.trim().toLowerCase();
  if (!q) return true;
  return [setting.key, texts.title, texts.description ?? setting.description].some((part) => part?.toLowerCase().includes(q));
}

/** The groups with only the settings that pass the filter; a group left empty is dropped. */
export function filterGroups(
  groups: readonly SettingGroup[],
  filter: SettingFilter,
  textsOf: (setting: SchoolSetting) => SettingTexts,
): SettingGroup[] {
  return groups
    .map((group) => ({ module: group.module, settings: group.settings.filter((s) => matchesSetting(s, textsOf(s), filter)) }))
    .filter((group) => group.settings.length > 0);
}

/** How many of a group's settings the school has set itself. */
export function ownCount(group: SettingGroup): number {
  return group.settings.filter((s) => s.source === "SCHOOL").length;
}

/** The id of a module's anchor on the page (the module name is a plain identifier). */
export function moduleAnchor(module: string): string {
  return `settings-${module.replace(/[^a-z0-9_-]/gi, "-")}`;
}
