import { useMemo, useState } from "react";
import { ArrowUpRight, BookOpen, Search } from "lucide-react";
import { useApp } from "./store";
import SourcePicker from "./SourcePicker";

const covers: Record<string, string> = { student_2026: "/handbook-cover.png", competitions_2024: "/competitions-cover.png", shuttle_20260907: "/shuttle-cover.png" };

export default function Library() {
  const { sources, sections, openSource } = useApp();
  const [query, setQuery] = useState("");
  const [source, setSource] = useState("");
  const filtered = useMemo(() => sections.filter(s => (!source || s.source_id === source) && `${s.title} ${s.description}`.includes(query)), [sections, source, query]);
  const categories = [...new Set(filtered.map(s => s.category))];
  return <div className="library-page">
    <div className="page-heading"><span className="eyebrow">DOCUMENTS</span><h1>资料目录</h1><p>{sources.length} 个资料来源 · {sections.length} 份正文</p></div>
    <div className="source-shelf">{sources.map(s => <button className={`source-book ${source === s.id ? "selected" : ""}`} key={s.id} onClick={() => setSource(source === s.id ? "" : s.id)}>
      {covers[s.id] ? <img src={covers[s.id]} alt={`${s.title}原始文件预览`} /> : <BookOpen size={32} />}<span><strong>{s.title}</strong><small>{!s.effective_until ? `${s.edition} 版` : s.edition.includes(s.effective_until) ? s.edition : `${s.edition} · 至 ${s.effective_until}`}</small></span>
    </button>)}</div>
    <div className="library-filter"><label className="search-input"><Search size={17} /><input aria-label="搜索制度或关键词" placeholder="搜索制度、比赛或关键词" value={query} onChange={e => setQuery(e.target.value)} /></label><SourcePicker variant="filter" sources={sources} value={source} label="筛选资料来源" allTitle="全部来源" allHint="显示所有资料" onChange={setSource} /></div>
    {categories.map(category => <section className="document-group" key={category}><h2>{category}</h2>{filtered.filter(s => s.category === category).map(s => <button className="document-row" key={s.id} onClick={() => openSource(s.id)}><BookOpen size={18} /><span><strong>{s.title.replace("中国矿业大学徐海学院", "")}</strong><small>{s.edition} · {Math.round(s.characters / 100) / 10} 千字符{s.table_count ? ` · ${s.table_count} 张表格` : ""}</small></span><ArrowUpRight size={17} /></button>)}</section>)}
    {!filtered.length && <div className="empty-state"><Search size={25} /><p>没有找到匹配的资料</p><button className="text-button" onClick={() => { setSource(""); setQuery(""); }}>清除筛选</button></div>}
  </div>;
}
