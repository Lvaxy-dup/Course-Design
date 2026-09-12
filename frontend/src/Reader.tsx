import { useEffect, useRef, useState } from "react";
import { ArrowDown, BookOpen, ExternalLink, LoaderCircle, X } from "lucide-react";
import { api } from "./api";
import { useApp } from "./store";
import type { DocumentRead } from "./types";
import Markdown from "./Markdown";

export default function Reader() {
  const reader = useApp(s => s.reader);
  const [document, setDocument] = useState<DocumentRead | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const dialog = useRef<HTMLDialogElement>(null);
  const scroller = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!reader) return;
    dialog.current?.showModal();
    let live = true;
    setDocument(null); setLoading(true); setError("");
    api.document(reader.sectionId, reader.citation?.cursor || 0, reader.citation?.revision).then(data => { if (live) { setDocument(data); scroller.current?.scrollTo(0, 0); } }).catch(e => { if (live) setError(e.message); }).finally(() => { if (live) setLoading(false); });
    return () => { live = false; };
  }, [reader]);
  const close = () => { dialog.current?.close(); useApp.setState({ reader: null }); };
  const loadMore = async () => {
    if (!document || document.next_cursor === null || loading) return;
    setLoading(true);
    try { const data = await api.document(document.section_id, document.next_cursor, document.knowledge_revision); setDocument({ ...data, blocks: [...document.blocks, ...data.blocks] }); }
    catch(e) { setError((e as Error).message); } finally { setLoading(false); }
  };
  if (!reader) return null;
  return <dialog className="reader-dialog" ref={dialog} onCancel={close} onClose={() => useApp.setState({ reader: null })} aria-label="资料原文">
    <header className="reader-header"><div><span className="eyebrow"><BookOpen size={14} />资料原文</span><h2>{document?.title || reader.citation?.title || "正在读取"}</h2></div><button className="icon-button" onClick={close} title="关闭原文" aria-label="关闭原文"><X size={20} /></button></header>
    {document && <div className="reader-meta"><span>{document.source.edition} 版</span>{reader.citation && <button className="text-button" onClick={() => useApp.setState({ reader: { sectionId: reader.sectionId } })}>从头阅读</button>}<a href={`/api/sources/${document.source.id}/pdf`} target="_blank" rel="noopener noreferrer" className="text-button">原始 PDF <ExternalLink size={13} /></a></div>}
    <div className="reader-content" ref={scroller}>
      {document?.source.effective_until && <p className="source-date-note">资料适用日期：{document.source.effective_from} 至 {document.source.effective_until}</p>}
      {reader.citation && <p className="source-note">本次回答实际查阅的原文。跨页表格的精确行页位置尚未逐一核验。</p>}
      {document?.blocks.map(block => <section className={`source-block ${reader.citation?.block_ids.includes(block.id) ? "cited-block" : ""}`} key={block.id}>
        {block.kind === "table" && block.table ? <div className="table-scroll"><table className="source-table"><tbody>{block.table.rows.map((_, row) => <tr key={row}>{block.table!.cells.filter(cell => cell.row === row).map(cell => <td key={cell.column} rowSpan={cell.rowspan} colSpan={cell.colspan}>{cell.text}</td>)}</tr>)}</tbody></table></div> : <Markdown text={block.text} />}
      </section>)}
      {error && <p className="error-notice" role="alert">{error}</p>}
      {loading && <div className="loading-row"><LoaderCircle className="spin" size={17} />正在读取原文</div>}
      {document?.next_cursor !== null && document && !loading && <button className="reader-more secondary-button" onClick={() => void loadMore()}><ArrowDown size={16} />继续阅读</button>}
      {document && document.next_cursor === null && !loading && <div className="document-end">原文结束</div>}
    </div>
  </dialog>;
}
