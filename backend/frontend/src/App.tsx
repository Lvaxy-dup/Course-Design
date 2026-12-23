import { useEffect, useRef, useState } from "react";
import { ArrowDown, ArrowUp, BookOpen, Calculator, Check, CheckCircle2, ChevronDown, Copy, GraduationCap, LoaderCircle, Menu, PanelLeft, RotateCcw, Square, ThumbsDown, ThumbsUp, Trophy } from "lucide-react";
import { useApp } from "./store";
import type { Message } from "./types";
import Sidebar from "./Sidebar";
import Reader from "./Reader";
import Library from "./Library";
import Markdown from "./Markdown";
import SourcePicker from "./SourcePicker";
import Emblem from "./Emblem";

function Composer({ home = false }: { home?: boolean }) {
  const { send, stop, streaming, sourceId, sources, health } = useApp();
  const [text, setText] = useState("");
  const field = useRef<HTMLTextAreaElement>(null);
  useEffect(() => { if (field.current) { field.current.style.height = "auto"; field.current.style.height = `${Math.min(field.current.scrollHeight, 180)}px`; } }, [text]);
  const submit = () => { if (text.trim() && !streaming) { const question = text; setText(""); void send(question); } };
  return <div className={`composer-area ${home ? "home-composer" : ""}`}><form className="composer" onSubmit={e => { e.preventDefault(); submit(); }}>
    <textarea ref={field} aria-label="输入你的校园问题" placeholder="关于学校规定、比赛或校园生活，你想问什么？" value={text} onChange={e => setText(e.target.value)} maxLength={4000} rows={2} onKeyDown={e => { if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) { e.preventDefault(); submit(); } }} />
    <div className="composer-toolbar"><SourcePicker sources={sources} value={sourceId} disabled={streaming} label="问答资料范围" allTitle="全部资料" allHint="在全部可读资料中查阅" onChange={id => useApp.setState({ sourceId: id })} />
      <span className="composer-spacer" />{text.length > 3600 && <span className="character-count">{text.length}/4000</span>}
      {streaming ? <button type="button" className="send-button" aria-label="停止生成" title="停止生成" onClick={stop}><Square size={15} fill="currentColor" /></button> : <button className="send-button" type="submit" aria-label="发送问题" title="发送" disabled={!text.trim() || !health?.model_configured}><ArrowUp size={21} /></button>}
    </div>
  </form><p className="disclaimer">回答仅供参考，请以学校现行文件为准。</p></div>;
}

function Home() {
  const send = useApp(s => s.send);
  const suggestions = [
    { icon: GraduationCap, label: "转专业有哪些申请条件？", category: "学业管理" },
    { icon: Trophy, label: "蓝桥杯属于什么竞赛级别？", category: "科技竞赛" },
    { icon: BookOpen, label: "挂科会影响奖学金评选吗？", category: "评奖评优" },
    { icon: Calculator, label: "平均学分绩点怎么计算？", category: "学业管理" },
  ];
  return <div className="home"><div className="home-heading"><span className="home-eyebrow">中国矿业大学徐海学院</span>
      <div className="home-heading-row"><Emblem size={44} /><h1>徐小海 Agent</h1></div><p>关于校园，你想了解什么？</p></div><Composer home />
    <div className="suggestions">{suggestions.map(({ icon: Icon, ...s }) => <button key={s.label} onClick={() => void send(s.label)}><span className="suggestion-icon"><Icon size={17} strokeWidth={1.6} /></span><span className="suggestion-copy">{s.label}<small>{s.category}</small></span><ArrowUp size={14} className="suggestion-arrow" /></button>)}</div>
    <button className="home-library-link" onClick={() => useApp.setState({ view: "library" })}><BookOpen size={14} />浏览资料目录 <span>→</span></button>
  </div>;
}

function Answer({ message, live, retry }: { message: Message; live: boolean; retry?: string }) {
  const { status, openSource, notify, feedback, send } = useApp();
  const [copied, setCopied] = useState(false);
  const steps = message.steps.filter(s => s.type === "tool_end");
  const copy = async () => {
    try { await navigator.clipboard.writeText(message.content.replace(/\[\[(S\d+)\]\]/g, (_, id: string) => `[${id.slice(1)}]`) + (message.citations.length ? "\n\n资料来源：\n" + message.citations.map(c => `[${c.id.slice(1)}] ${c.title}（${c.edition}）`).join("\n") : "")); setCopied(true); setTimeout(() => setCopied(false), 1800); }
    catch { notify("复制失败，请检查浏览器权限。"); }
  };
  return <article className="answer"><div className="answer-brand"><BookOpen size={18} /><span>徐小海 Agent</span>{live && <LoaderCircle size={14} className="spin" />}</div>
    {(message.steps.length > 0 || (live && !message.content)) && <details className="research" open={live && !message.content}><summary>{live ? <LoaderCircle size={14} className="spin" /> : <CheckCircle2 size={14} />}<span>{live ? status || "正在查阅" : `已完成 ${steps.length} 次资料查阅`}</span><ChevronDown size={13} /></summary><div className="research-steps">{steps.map(step => <div key={step.id}><Check size={12} /><span>{step.label}</span><strong>{step.title}</strong></div>)}{live && <div className="muted">{status}</div>}</div></details>}
    {message.content && <div className={message.status === "failed" ? "answer-error" : ""}><Markdown text={message.content} citations={message.citations} /></div>}
    {!live && message.citations.length > 0 && <div className="citation-list">{message.citations.map(c => <button key={c.id} onClick={() => openSource(c.section_id, c)} title={c.title}><span>{c.id.slice(1)}</span><BookOpen size={13} /><strong>{c.title.replace("中国矿业大学徐海学院", "")}</strong><small>{c.edition}</small></button>)}</div>}
    {!live && <div className="answer-actions"><button className="icon-button" title="复制回答" aria-label="复制回答" onClick={() => void copy()}>{copied ? <Check size={15} /> : <Copy size={15} />}</button><button className={`icon-button ${message.feedback === 1 ? "selected" : ""}`} title="回答有帮助" aria-label="回答有帮助" onClick={() => void feedback(message.id, message.feedback === 1 ? 0 : 1)}><ThumbsUp size={15} /></button><button className={`icon-button ${message.feedback === -1 ? "selected" : ""}`} title="回答需要改进" aria-label="回答需要改进" onClick={() => void feedback(message.id, message.feedback === -1 ? 0 : -1)}><ThumbsDown size={15} /></button>{retry && <button className="icon-button" title="重新回答" aria-label="重新回答" onClick={() => void send(retry)}><RotateCcw size={15} /></button>}{message.status === "cancelled" && <span className="muted">已停止</span>}</div>}
  </article>;
}

export default function App() {
  const s = useApp();
  const scroll = useRef<HTMLDivElement>(null);
  const stick = useRef(true);
  const [jump, setJump] = useState(false);
  useEffect(() => { void s.init(); }, []);
  useEffect(() => { if (stick.current) scroll.current?.scrollTo({ top: scroll.current.scrollHeight }); }, [s.messages, s.status]);
  useEffect(() => { stick.current = true; }, [s.activeId]);
  const onScroll = () => { const el = scroll.current; if (!el) return; stick.current = el.scrollHeight - el.scrollTop - el.clientHeight < 100; setJump(!stick.current); };
  const title = s.conversations.find(c => c.id === s.activeId)?.title || "新对话";
  return <div className="app-shell"><Sidebar /><main className="main-stage"><header className="topbar"><div className="topbar-left"><button className="icon-button mobile-only" title="打开导航" aria-label="打开导航" onClick={() => useApp.setState({ sidebar: true })}><Menu size={20} /></button>{s.collapsed && <button className="icon-button desktop-only" title="展开导航" aria-label="展开导航" onClick={s.toggleSidebar}><PanelLeft size={19} /></button>}<span>{s.view === "library" ? "资料目录" : s.activeId ? title : "校园问答"}</span></div><span className="edition-label"><span className={`service-dot ${s.health?.model_configured ? "online" : ""}`} /><span>{s.sources.find(source => source.id === s.sourceId)?.title || "全部校园资料"}</span></span></header>
    {!s.ready ? <div className="connection-state"><LoaderCircle className="spin" size={24} /><p>正在连接校园资料</p></div> : s.error ? <div className="connection-state"><BookOpen size={30} /><h2>暂时无法连接服务</h2><p>{s.error}</p><button className="primary-button" onClick={() => void s.init()}>重新连接</button></div> : <>
      <div className="main-scroll" ref={scroll} onScroll={onScroll}>{s.view === "library" ? <Library /> : !s.messages.length ? <Home /> : <div className="transcript">{s.hasMore && <button className="text-button older-button" onClick={() => void s.loadOlder()}>更早的消息</button>}{s.messages.map((m, i) => m.role === "user" ? <div className="user-message" key={m.id}><div>{m.content}</div></div> : <Answer key={m.id} message={m} live={s.streaming && i === s.messages.length - 1} retry={s.messages[i - 1]?.content} />)}</div>}</div>
      {jump && s.view === "chat" && s.messages.length > 0 && <button className="jump-button icon-button" aria-label="回到最新消息" title="回到最新消息" onClick={() => { stick.current = true; scroll.current?.scrollTo({ top: scroll.current.scrollHeight, behavior: "smooth" }); }}><ArrowDown size={18} /></button>}
      {s.view === "chat" && s.messages.length > 0 && <Composer />}
    </>}
  </main><Reader />{s.toast && <div className="toast" role="status">{s.toast}</div>}</div>;
}
