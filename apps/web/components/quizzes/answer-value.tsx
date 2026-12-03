import type { Described } from "@/lib/quizzes/describe";

/** An answer in the words of its options, as plain text. */
export function AnswerValue({ value, labels }: { value: Described; labels: { none: string; yes: string; no: string } }) {
  switch (value.kind) {
    case "none":
      return <span className="text-muted-foreground">{labels.none}</span>;
    case "bool":
      return <span>{value.value ? labels.yes : labels.no}</span>;
    case "text":
      return <span className="break-words whitespace-pre-wrap">{value.text}</span>;
    case "list": {
      const List = value.ordered ? "ol" : "ul";
      return (
        <List className={value.ordered ? "list-decimal ps-5" : "list-disc ps-5"}>
          {value.items.map((item, i) => (
            <li key={i} className="break-words">
              {item}
            </li>
          ))}
        </List>
      );
    }
    case "pairs":
      return (
        <ul className="flex flex-col gap-0.5">
          {value.pairs.map(([left, right], i) => (
            <li key={i} className="break-words">
              {left} <span aria-hidden>→</span> {right}
            </li>
          ))}
        </ul>
      );
  }
}
