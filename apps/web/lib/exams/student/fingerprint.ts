import type { QuizAnswer } from "@/lib/quizzes/types";

/**
 * One text per answer, so that "is it the same answer?" can be asked of what this screen holds and what the school holds. It
 * follows what the API does to an answer before storing it: text loses control and invisible characters, line ends become `\n`
 * and the ends are trimmed; an empty answer is no answer (''); the order of ticked choices and of matched pairs does not matter.
 * It says nothing about whether an answer is right. (The phone has the same rules.)
 */
const invisible = (code: number): boolean =>
  (code >= 0x200b && code <= 0x200f) || (code >= 0x202a && code <= 0x202e) || (code >= 0x2060 && code <= 0x206f) || code === 0xfeff || code === 0x061c || code === 0x180e;

const control = (code: number): boolean => (code < 0x20 && code !== 0x09 && code !== 0x0a) || (code >= 0x7f && code <= 0x9f);

function cleanText(raw: string): string {
  return Array.from(raw.replace(/\r\n?/g, "\n"))
    .filter((char) => !control(char.codePointAt(0)!) && !invisible(char.codePointAt(0)!))
    .join("")
    .trim();
}

export function fingerprint(answer: QuizAnswer | null | undefined): string {
  if (!answer) return "";
  if (answer.optionId) return JSON.stringify(["one", answer.optionId]);
  if (answer.optionIds?.length) return JSON.stringify(["some", [...answer.optionIds].sort()]);
  if (answer.value === true || answer.value === false) return JSON.stringify(["value", answer.value]);
  if (typeof answer.text === "string") {
    const text = cleanText(answer.text);
    return text ? JSON.stringify(["text", text]) : "";
  }
  if (typeof answer.number === "number") return JSON.stringify(["number", answer.number]);
  if (answer.pairs?.length) return JSON.stringify(["pairs", answer.pairs.map((pair) => [pair.leftId, pair.rightId]).sort()]);
  if (answer.order?.length) return JSON.stringify(["order", answer.order]);
  return "";
}
