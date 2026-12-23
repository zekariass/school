import type { SemanticColors } from '@school/design-tokens';

/**
 * The look of the shared controls as pure functions of the theme colours (the new look, `docs/design/mobile/concept-2.md`):
 * the components in `components/ui` only apply what is decided here, so the pairs can be tested for contrast without a device.
 */

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'destructive';
/** Large is the main action of a screen (56), Medium the default of a form or a row of actions (48), Dense a table-like action or a chip-sized one (40). */
export type ButtonSize = 'large' | 'medium' | 'dense';

export interface ButtonLook {
  background: string;
  /** Background while pressed. */
  pressed: string;
  /** Label colour. */
  foreground: string;
  /** Border colour; `transparent` when the variant has none. */
  border: string;
  /** Border width in px. */
  borderWidth: number;
}

/** Primary: solid violet, white text. Secondary: raised surface with a strong 1.5 px border. Ghost (tertiary): text only, in the brand text colour. Destructive: soft red with a red border. */
export function buttonLook(variant: ButtonVariant, c: SemanticColors, controlBorder: number): ButtonLook {
  switch (variant) {
    case 'primary':
      return { background: c.primary, pressed: c.primaryPressed, foreground: c.primaryForeground, border: 'transparent', borderWidth: 0 };
    case 'secondary':
      return { background: c.raised, pressed: c.pressed, foreground: c.foreground, border: c.borderStrong, borderWidth: controlBorder };
    case 'ghost':
      return { background: 'transparent', pressed: c.raised, foreground: c.brand, border: 'transparent', borderWidth: 0 };
    case 'destructive':
      return { background: c.dangerSoft, pressed: c.pressed, foreground: c.destructive, border: c.destructive, borderWidth: controlBorder };
  }
}

/** The extra touch area a control needs around it so its target is at least `min` points tall (a 40 pt Dense button gets 2 pt a side), and never less than the usual 4. */
export function hitSlopFor(height: number, min: number): number {
  return Math.max(4, Math.ceil((min - height) / 2));
}

/**
 * Side padding of a button. A text-only (ghost) button that hugs its label has none, so its words line up with the text and
 * fields above it (a link, not a box); it gets the same amount back as touch area (`buttonSideSlop`). Every other button keeps 20.
 */
export function buttonPaddingX(variant: ButtonVariant, fullWidth: boolean): number {
  return variant === 'ghost' && !fullWidth ? 0 : 20;
}

/** Extra horizontal touch area of a button: the padding a hugging ghost button gave up, else the usual 4. */
export function buttonSideSlop(variant: ButtonVariant, fullWidth: boolean): number {
  return variant === 'ghost' && !fullWidth ? 12 : 4;
}

export type FieldState = 'rest' | 'focus' | 'error';

/** Text field: the raised fill and a 1.5 px control border at rest, a 2 px ring border when focused, a 2 px danger border on error. */
export function fieldLook(state: FieldState, c: SemanticColors, widths: { control: number; focus: number }): { borderColor: string; borderWidth: number; backgroundColor: string } {
  if (state === 'error') return { borderColor: c.destructive, borderWidth: widths.focus, backgroundColor: c.raised };
  if (state === 'focus') return { borderColor: c.ring, borderWidth: widths.focus, backgroundColor: c.raised };
  return { borderColor: c.input, borderWidth: widths.control, backgroundColor: c.raised };
}

export type NoticeTone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export interface NoticeLook {
  /** Soft fill of the whole notice. */
  background: string;
  /** The 4 px bar on the start side and the icon's tone. */
  bar: string;
  /** Icon and title colour (a text tone: 4.5:1 on `background`). */
  ink: string;
}

export function noticeLook(tone: NoticeTone, c: SemanticColors): NoticeLook {
  switch (tone) {
    case 'info':
      return { background: c.infoSoft, bar: c.infoFill, ink: c.info };
    case 'success':
      return { background: c.successSoft, bar: c.successFill, ink: c.success };
    case 'warning':
      return { background: c.warningSoft, bar: c.warningFill, ink: c.warning };
    case 'danger':
      return { background: c.dangerSoft, bar: c.dangerFill, ink: c.destructive };
    case 'neutral':
      return { background: c.raised, bar: c.neutralFill, ink: c.foreground };
  }
}

export type TagTone = 'neutral' | 'primary' | 'success' | 'warning' | 'danger' | 'info';

/** Tag and status pill: soft fill, tone text, and for the four status tones a dot in the tone's solid fill. */
export function tagLook(tone: TagTone, c: SemanticColors): { background: string; ink: string; dot: string | null } {
  switch (tone) {
    case 'primary':
      return { background: c.primarySoft, ink: c.brand, dot: null };
    case 'success':
      return { background: c.successSoft, ink: c.success, dot: c.successFill };
    case 'warning':
      return { background: c.warningSoft, ink: c.warning, dot: c.warningFill };
    case 'danger':
      return { background: c.dangerSoft, ink: c.destructive, dot: c.dangerFill };
    case 'info':
      return { background: c.infoSoft, ink: c.info, dot: c.infoFill };
    case 'neutral':
      return { background: c.raised, ink: c.foreground, dot: null };
  }
}

/** Avatars are rounded squares: radius 8, and 12 from 56 px. */
export function avatarRadius(size: number): number {
  return size >= 56 ? 12 : 8;
}

/** The scrim behind sheets and dialogs: the scrim token at 60 %. */
export const SCRIM_OPACITY = 0.6;
