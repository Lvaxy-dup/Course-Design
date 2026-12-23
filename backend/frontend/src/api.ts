import type { Conversation, DocumentRead, Health, Message, Section, Source, StreamEvent } from "./types";

let csrf = "";

async function error(response: Response) {
  try {
    const value = await response.json();
    return typeof value.detail === "string" ? value.detail : `请求未成功（${response.status}）`;
  } catch { return `请求未成功（${response.status}）`; }
}

async function request<T>(path: string, method = "GET", body?: unknown): Promise<T> {
  const response = await fetch(`/api${path}`, { method, credentials: "include", headers: {
    "Content-Type": "application/json", "X-CSRF-Token": csrf,
  }, body: body === undefined ? undefined : JSON.stringify(body) });
  if (!response.ok) throw new Error(await error(response));
  return response.json();
}

export const api = {
  async init() { const session = await request<{ csrf_token: string }>("/session"); csrf = session.csrf_token; },
  health: () => request<Health>("/health"),
  conversations: () => request<{ conversations: Conversation[] }>("/conversations"),
  create: () => request<Conversation>("/conversations", "POST"),
  conversation: (id: string, before?: number) => request<Conversation & { messages: Message[]; has_more: boolean }>(`/conversations/${id}${before ? `?before=${before}` : ""}`),
  rename: (id: string, title: string) => request(`/conversations/${id}`, "PATCH", { title }),
  remove: (id: string) => request(`/conversations/${id}`, "DELETE"),
  stop: (id: string) => request(`/conversations/${id}/stop`, "POST"),
  feedback: (id: string, value: number) => request(`/messages/${id}/feedback`, "POST", { value }),
  catalog: () => request<{ items: Section[]; sources: Source[] }>("/knowledge/catalog"),
  document: (id: string, cursor = 0, revision?: string) => request<DocumentRead>(`/knowledge/sections/${encodeURIComponent(id)}?cursor=${cursor}${revision ? `&revision=${encodeURIComponent(revision)}` : ""}`),
};

export async function stream(id: string, message: string, source_id: string | null, onEvent: (e: StreamEvent) => void, signal: AbortSignal) {
  const response = await fetch(`/api/conversations/${id}/stream`, { method: "POST", credentials: "include", signal,
    headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
    body: JSON.stringify({ request_id: crypto.randomUUID(), message, source_id }) });
  if (!response.ok || !response.body) throw new Error(await error(response));
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "", completed = false;
  try {
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const frames = buffer.split(/\r?\n\r?\n/);
      buffer = frames.pop() || "";
      for (const frame of frames) {
        const data = frame.split(/\r?\n/).filter(line => line.startsWith("data:")).map(line => line.slice(5).trimStart()).join("\n");
        if (!data) continue;
        const event = JSON.parse(data) as StreamEvent;
        onEvent(event);
        if (event.type === "done") completed = true;
      }
    }
    if (!completed) throw new Error("连接中断，回答可能尚未完成。请刷新对话后查看或重试。");
  } finally { reader.releaseLock(); }
}
