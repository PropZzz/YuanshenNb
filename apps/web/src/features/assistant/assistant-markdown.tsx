import type { ReactNode } from "react";

function inline(text: string): ReactNode[] {
  const parts: ReactNode[] = [], expression = /(\*\*[^*\n]+\*\*|`[^`\n]+`)/g;
  let offset = 0;
  for (const match of text.matchAll(expression)) {
    const index = match.index ?? 0;
    if (index > offset) parts.push(text.slice(offset, index));
    const value = match[0];
    parts.push(value.startsWith("`") ? <code key={index}>{value.slice(1, -1)}</code> : <strong key={index}>{value.slice(2, -2)}</strong>);
    offset = index + value.length;
  }
  if (offset < text.length) parts.push(text.slice(offset));
  return parts;
}

// A deliberately small text-only subset. HTML and URLs remain literal React text.
export function AssistantMarkdown({ text }: { text: string }) {
  const lines = text.replace(/\r\n?/g, "\n").split("\n"), blocks: ReactNode[] = [];
  const list = (line: string) => /^\s{0,3}([-*]|\d+\.)\s+(.+)$/.exec(line);
  for (let index = 0; index < lines.length;) {
    if (!lines[index].trim()) { index++; continue; }
    const start = index, entry = list(lines[index]);
    if (entry) {
      const ordered = /\d/.test(entry[1]), items: ReactNode[] = [];
      while (index < lines.length) {
        const item = list(lines[index]);
        if (!item || /\d/.test(item[1]) !== ordered) break;
        items.push(<li key={index}>{inline(item[2])}</li>); index++;
      }
      blocks.push(ordered ? <ol key={start} start={parseInt(entry[1], 10)}>{items}</ol> : <ul key={start}>{items}</ul>);
    } else if (/^\s*>/.test(lines[index])) {
      const quote: string[] = [];
      while (index < lines.length && /^\s*>/.test(lines[index])) quote.push(lines[index++].replace(/^\s*>\s?/, ""));
      blocks.push(<blockquote key={start}>{inline(quote.join("\n"))}</blockquote>);
    } else {
      const paragraph: string[] = [];
      while (index < lines.length && lines[index].trim() && !list(lines[index]) && !/^\s*>/.test(lines[index])) paragraph.push(lines[index++]);
      blocks.push(<p key={start}>{inline(paragraph.join("\n"))}</p>);
    }
  }
  return <div className="assistant-markdown">{blocks}</div>;
}
