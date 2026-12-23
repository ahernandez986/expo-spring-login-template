export interface Span {
  text: string;
  bold: boolean;
}

export type Block =
  | { kind: 'title' | 'heading'; text: string }
  | { kind: 'paragraph' | 'item'; spans: Span[] };

function toSpans(text: string): Span[] {
  return text
    .split('**')
    .map((part, index) => ({ text: part, bold: index % 2 === 1 }))
    .filter((span) => span.text);
}

/** The part of Markdown that docs/aviso-de-privacidad.md uses. Anything else shows as it is written. */
export function parseMarkdown(content: string): Block[] {
  return content
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line): Block => {
      if (line.startsWith('# ')) {
        return { kind: 'title', text: line.slice(2) };
      }
      if (line.startsWith('## ')) {
        return { kind: 'heading', text: line.slice(3) };
      }
      return line.startsWith('- ')
        ? { kind: 'item', spans: toSpans(line.slice(2)) }
        : { kind: 'paragraph', spans: toSpans(line) };
    });
}
