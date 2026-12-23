import { memo } from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import type { Citation } from "./types";
import { useApp } from "./store";

export default memo(function Markdown({ text, citations = [] }: { text: string; citations?: Citation[] }) {
  const openSource = useApp(s => s.openSource);
  const transformed = text.replace(/\[\[(S\d+)\]\]/g, (_, id: string) => citations.some(c => c.id === id) ? `[${id.slice(1)}](#source-${id})` : "");
  return <div className="markdown"><ReactMarkdown remarkPlugins={[remarkGfm]} components={{
    a({ href, children }) {
      const citation = href?.startsWith("#source-") ? citations.find(c => c.id === href.slice(8)) : null;
      return citation ? <button className="citation-inline" title={citation.title} aria-label={`来源 ${citation.id.slice(1)}：${citation.title}`} onClick={() => openSource(citation.section_id, citation)}>{children}</button>
        : <a href={href} target="_blank" rel="noopener noreferrer">{children}</a>;
    },
    table({ children }) { return <div className="table-scroll"><table>{children}</table></div>; },
  }}>{transformed}</ReactMarkdown></div>;
});
