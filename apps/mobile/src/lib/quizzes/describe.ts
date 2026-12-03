import type { QuestionType, QuizOption } from './types';

/**
 * An answer-shaped value (what a student wrote, or what the API sent to show beside it) turned into the words of the options.
 * It only names what it is given: it compares nothing and decides nothing.
 */
export interface AnswerShape {
  optionId?: string;
  optionIds?: readonly string[];
  value?: boolean;
  text?: string;
  acceptedAnswers?: readonly string[];
  number?: number;
  pairs?: readonly { leftId: string; rightId: string }[];
  order?: readonly string[];
}

export type Described =
  | { kind: 'none' }
  | { kind: 'text'; text: string }
  | { kind: 'bool'; value: boolean }
  | { kind: 'list'; items: string[]; ordered: boolean }
  | { kind: 'pairs'; pairs: [string, string][] };

export function describeAnswer(type: QuestionType, options: readonly QuizOption[], targets: readonly QuizOption[], value: AnswerShape | null | undefined): Described {
  const none: Described = { kind: 'none' };
  if (!value) return none;
  const optionText = (id: string) => options.find((o) => o.id === id)?.text ?? id;
  const targetText = (id: string) => targets.find((o) => o.id === id)?.text ?? id;
  const list = (items: string[], ordered = false): Described => (items.length ? { kind: 'list', items, ordered } : none);
  switch (type) {
    case 'SINGLE_CHOICE':
      return value.optionId ? { kind: 'text', text: optionText(value.optionId) } : none;
    case 'MULTI_CHOICE':
      return list((value.optionIds ?? []).map(optionText));
    case 'TRUE_FALSE':
      return value.value === undefined || value.value === null ? none : { kind: 'bool', value: value.value };
    case 'SHORT_TEXT':
      if (value.text) return { kind: 'text', text: value.text };
      return list([...(value.acceptedAnswers ?? [])]);
    case 'ESSAY':
      return value.text ? { kind: 'text', text: value.text } : none;
    case 'NUMERIC':
      return value.number === undefined || value.number === null ? none : { kind: 'text', text: String(value.number) };
    case 'MATCHING':
      return value.pairs?.length ? { kind: 'pairs', pairs: value.pairs.map((p) => [optionText(p.leftId), targetText(p.rightId)]) } : none;
    case 'ORDERING':
      return list((value.order ?? []).map(optionText), true);
  }
}
