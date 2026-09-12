import { create } from "zustand";
import { api, stream } from "./api";
import type { Citation, Conversation, Health, Message, Section, Source, StreamEvent } from "./types";

interface State {
  ready: boolean; error: string; health: Health | null; conversations: Conversation[]; messages: Message[];
  sections: Section[]; sources: Source[]; activeId: string | null; streaming: boolean; status: string;
  sourceId: string; view: "chat" | "library"; sidebar: boolean; collapsed: boolean; theme: string; hasMore: boolean;
  toast: string; reader: { sectionId: string; citation?: Citation } | null;
  toggleSidebar(): void;
  init(): Promise<void>; refresh(): Promise<void>; open(id: string): Promise<void>; newChat(): void;
  send(text: string): Promise<void>; stop(): void; rename(id: string, title: string): Promise<void>;
  remove(id: string): Promise<void>; loadOlder(): Promise<void>; feedback(id: string, value: number): Promise<void>;
  notify(text: string): void; toggleTheme(): void; openSource(sectionId: string, citation?: Citation): void;
}

let controller: AbortController | null = null;
let generation = 0;
let initialization: Promise<void> | null = null;
let toastTimer: ReturnType<typeof setTimeout>;
const storedTheme = (() => { try { return localStorage.getItem("xh:theme") || "light"; } catch { return "light"; } })();
const storedCollapsed = (() => { try { return localStorage.getItem("xh:sidebar") === "collapsed"; } catch { return false; } })();
document.documentElement.dataset.theme = storedTheme;

export const useApp = create<State>((set, get) => ({
  ready: false, error: "", health: null, conversations: [], messages: [], sections: [], sources: [],
  activeId: null, streaming: false, status: "", sourceId: "", view: "chat", sidebar: false,
  collapsed: storedCollapsed, theme: storedTheme, hasMore: false, toast: "", reader: null,
  async init() {
    if (initialization) return initialization;
    initialization = (async () => {
      try {
        await api.init();
        const [health, conversations, catalog] = await Promise.all([api.health(), api.conversations(), api.catalog()]);
        set({ ready: true, error: "", health, conversations: conversations.conversations, sections: catalog.items, sources: catalog.sources });
        const id = location.hash.match(/^#\/c\/([\w-]+)$/)?.[1];
        if (id) await get().open(id);
      } catch (e) { set({ ready: true, error: (e as Error).message || "无法连接服务" }); }
      finally { initialization = null; }
    })();
    return initialization;
  },
  async refresh() { const data = await api.conversations(); set({ conversations: data.conversations }); },
  async open(id) {
    get().stop(); const selection = ++generation;
    set({ streaming: false, status: "" });
    try {
      const data = await api.conversation(id);
      if (selection !== generation) return;
      set({ activeId: id, messages: data.messages, hasMore: data.has_more, view: "chat", sidebar: false, streaming: false });
      history.replaceState(null, "", `#/c/${id}`);
    } catch (e) { get().notify((e as Error).message); }
  },
  newChat() {
    get().stop(); generation += 1;
    set({ activeId: null, messages: [], streaming: false, status: "", hasMore: false, view: "chat", sidebar: false, reader: null });
    history.replaceState(null, "", location.pathname);
  },
  async send(text) {
    if (get().streaming || !text.trim()) return;
    const run = ++generation;
    controller = new AbortController();
    const signal = controller.signal;
    const sourceId = get().sourceId;
    const user: Message = { id: crypto.randomUUID(), role: "user", content: text.trim(), status: "completed", citations: [], steps: [], feedback: 0, created_at: Date.now()/1000 };
    let bot: Message = { ...user, id: crypto.randomUUID(), role: "assistant", content: "", status: "generating" };
    set({ messages: [...get().messages, user, bot], streaming: true, view: "chat", status: "正在连接", sidebar: false });
    const update = () => { if (run === generation) set(s => ({ messages: [...s.messages.slice(0, -1), { ...bot }] })); };
    try {
      let id = get().activeId;
      if (!id) {
        const conversation = await api.create(); id = conversation.id;
        if (run !== generation || signal.aborted) return;
        set({ activeId: id, conversations: [conversation, ...get().conversations] });
        history.replaceState(null, "", `#/c/${id}`);
      }
      await stream(id, text.trim(), sourceId || null, (event: StreamEvent) => {
        if (run !== generation) return;
        switch (event.type) {
          case "meta": bot.id = event.message_id; break;
          case "status": set({ status: event.message }); break;
          case "delta": bot.content += event.text; break;
          case "citation": bot.citations = [...bot.citations, event.citation]; break;
          case "tool_start": bot.content = ""; bot.steps = [...bot.steps, event]; break;
          case "tool_end": bot.steps = [...bot.steps, event]; break;
          case "answer_final": bot.content = event.content; bot.citations = event.citations; bot.status = event.status; break;
          case "error": bot.content = event.message; bot.status = "failed"; break;
          case "done": bot = { ...bot, content: event.content, citations: event.citations, steps: event.steps, status: event.status }; break;
        }
        update();
      }, signal);
    } catch (e) {
      bot.status = (e as Error).name === "AbortError" ? "cancelled" : "failed";
      if (bot.status === "failed" || !bot.content) bot.content = bot.status === "cancelled" ? "生成已停止。" : (e as Error).message;
      update();
    } finally {
      if (run === generation) { controller = null; set({ streaming: false, status: "" }); }
      void get().refresh().catch(() => {});
    }
  },
  stop() {
    if (!get().streaming) return;
    const id = get().activeId;
    if (id) void api.stop(id).catch(() => {});
    controller?.abort();
  },
  async rename(id, title) { try { await api.rename(id, title); await get().refresh(); } catch(e) { get().notify((e as Error).message); } },
  async remove(id) {
    try { await api.remove(id); if (id === get().activeId) get().newChat(); await get().refresh(); }
    catch(e) { get().notify((e as Error).message); }
  },
  async loadOlder() {
    const id = get().activeId; if (!id || !get().messages.length) return;
    try { const data = await api.conversation(id, get().messages[0].created_at);
      if (get().activeId === id) set(s => ({ messages: [...data.messages, ...s.messages], hasMore: data.has_more }));
    } catch(e) { get().notify((e as Error).message); }
  },
  async feedback(id, value) {
    try { await api.feedback(id, value); set(s => ({ messages: s.messages.map(m => m.id === id ? { ...m, feedback: value } : m) })); }
    catch(e) { get().notify((e as Error).message); }
  },
  notify(text) { clearTimeout(toastTimer); set({ toast: text }); toastTimer = setTimeout(() => set({ toast: "" }), 3500); },
  toggleSidebar() { const collapsed = !get().collapsed;
    try { localStorage.setItem("xh:sidebar", collapsed ? "collapsed" : "open"); } catch { /* Storage may be disabled. */ } set({ collapsed }); },
  toggleTheme() { const theme = get().theme === "light" ? "dark" : "light"; document.documentElement.dataset.theme = theme;
    try { localStorage.setItem("xh:theme", theme); } catch { /* Storage may be disabled. */ } set({ theme }); },
  openSource(sectionId, citation) { set({ reader: { sectionId, citation }, sidebar: false }); },
}));
