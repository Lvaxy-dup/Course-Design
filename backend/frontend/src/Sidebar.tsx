import { useEffect, useRef, useState } from "react";
import { Library, MessageSquare, Moon, PanelLeftClose, PencilLine, Plus, Search, Sun, Trash2, X } from "lucide-react";
import { useApp } from "./store";
import Emblem from "./Emblem";

export default function Sidebar() {
  const s = useApp();
  const [query, setQuery] = useState("");
  const [action, setAction] = useState<{ id: string; title: string; type: "rename" | "delete" } | null>(null);
  const [title, setTitle] = useState("");
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => { if (action) dialog.current?.showModal(); }, [action]);
  const close = () => { dialog.current?.close(); setAction(null); };
  const confirm = async () => {
    if (!action) return;
    if (action.type === "rename") { if (!title.trim()) return; await s.rename(action.id, title.trim()); }
    else await s.remove(action.id);
    close();
  };
  return <>
    {s.sidebar && <button className="sidebar-backdrop" aria-label="关闭导航" onClick={() => useApp.setState({ sidebar: false })} />}
    <aside className={`sidebar ${s.sidebar ? "is-open" : ""} ${s.collapsed ? "is-collapsed" : ""}`}>
      <div className="brand-row"><button className="brand" onClick={s.newChat}><Emblem size={26} /><span>徐小海<span className="brand-small"> Agent</span></span></button>
        <button className="icon-button mobile-only" title="收起导航" aria-label="收起导航" onClick={() => useApp.setState({ sidebar: false })}><PanelLeftClose size={18} /></button>
        <button className="icon-button desktop-only" title="收起导航" aria-label="收起导航" onClick={s.toggleSidebar}><PanelLeftClose size={18} /></button></div>
      <button className="new-chat" onClick={s.newChat}><Plus size={18} /><span>新对话</span><PencilLine size={15} /></button>
      <button className={`nav-row ${s.view === "library" ? "active" : ""}`} onClick={() => useApp.setState({ view: "library", sidebar: false })}><Library size={18} />资料目录<span className="nav-count">{s.sources.length}</span></button>
      <label className="history-search"><Search size={15} /><input aria-label="搜索对话" value={query} onChange={e => setQuery(e.target.value)} placeholder="搜索对话" /></label>
      <div className="history-label">最近对话</div>
      <nav className="history-list" aria-label="对话历史">
        {!s.conversations.length && <p className="history-empty">还没有对话</p>}
        {s.conversations.filter(c => c.title.includes(query)).map(c => <div key={c.id} className={`conversation-row ${s.activeId === c.id && s.view === "chat" ? "active" : ""}`}>
          <button className="conversation-open" onClick={() => void s.open(c.id)} title={c.title}><MessageSquare size={14} /><span>{c.title}</span></button>
          <div className="conversation-actions"><button title="重命名" aria-label={`重命名 ${c.title}`} onClick={() => { setTitle(c.title); setAction({ ...c, type: "rename" }); }}><PencilLine size={13} /></button><button title="删除对话" aria-label={`删除 ${c.title}`} onClick={() => setAction({ ...c, type: "delete" })}><Trash2 size={13} /></button></div>
        </div>)}
      </nav>
      <div className="sidebar-footer"><span className={`service-dot ${s.health?.model_configured ? "online" : ""}`} /><span>{s.health?.model_configured ? "问答服务已连接" : "服务未连接"}</span><button className="icon-button" onClick={s.toggleTheme} title={s.theme === "light" ? "切换深色" : "切换浅色"} aria-label="切换主题">{s.theme === "light" ? <Moon size={17} /> : <Sun size={17} />}</button></div>
    </aside>
    <dialog className="small-dialog" ref={dialog} onCancel={close} onClose={() => setAction(null)}>
      <div className="dialog-heading"><h2>{action?.type === "rename" ? "重命名对话" : "删除这段对话？"}</h2><button className="icon-button" onClick={close} aria-label="关闭"><X size={18} /></button></div>
      {action?.type === "rename" ? <input className="text-input" aria-label="对话名称" autoFocus maxLength={80} value={title} onChange={e => setTitle(e.target.value)} onKeyDown={e => { if (e.key === "Enter") void confirm(); }} /> : <p className="muted">“{action?.title}”及其中的消息将被删除。</p>}
      <div className="dialog-actions"><button className="secondary-button" onClick={close}>取消</button><button className={action?.type === "delete" ? "danger-button" : "primary-button"} onClick={() => void confirm()}>{action?.type === "delete" ? "删除" : "保存"}</button></div>
    </dialog>
  </>;
}
