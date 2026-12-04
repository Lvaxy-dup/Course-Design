export interface Source { id: string; title: string; edition: string; date_status?: string; effective_from?: string | null; effective_until?: string | null }
export interface Section { id: string; title: string; source_id: string; edition: string; category: string; description: string; characters: number; table_count: number }
export interface Citation { id: string; section_id: string; title: string; source_id: string; edition: string; revision: string; cursor: number; block_ids: string[]; excerpt: string; pdf_pages_candidate: number[] | null }
export interface Step { type: "tool_start" | "tool_end"; id: string; name: string; label: string; title?: string; ok?: boolean }
export interface Message { id: string; role: "user" | "assistant"; content: string; status: string; citations: Citation[]; steps: Step[]; feedback: number; created_at: number }
export interface Conversation { id: string; title: string; updated_at: number; created_at: number; generating: boolean }
export interface Health { status: string; model: string; model_configured: boolean; source_count: number }
export interface TableCell { row: number; column: number; text: string; rowspan: number; colspan: number }
export interface ContentBlock { id: string; kind: string; text: string; table?: { cells: TableCell[]; rows: string[][] }; location: { printed_pages_candidate?: string[]; page_mapping_status: string } }
export interface DocumentRead { section_id: string; title: string; source: Source; blocks: ContentBlock[]; next_cursor: number | null; knowledge_revision: string }
export type StreamEvent =
  | { type: "meta"; conversation_id: string; message_id: string }
  | { type: "status"; message: string }
  | { type: "delta"; text: string }
  | { type: "citation"; citation: Citation }
  | Step
  // Emitted only when the request advertises the corresponding phone tool.
  | { type: "tool_request"; call_id: string; step_id: string; name: string; label: string; arguments: Record<string, unknown>; requires_confirmation: boolean }
  | { type: "answer_final"; content: string; citations: Citation[]; status: string }
  | { type: "error"; message: string }
  // Opted-in phone clients can receive status "waiting_tool" before continuing in another stream.
  | { type: "done"; message_id: string; content: string; citations: Citation[]; steps: Step[]; status: string; saved?: boolean };
