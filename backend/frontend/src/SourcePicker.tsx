import { useEffect, useId, useRef, useState } from "react";
import { BookOpen, Check, ChevronDown } from "lucide-react";
import type { Source } from "./types";

/* 原生 select 的下拉列表由系统绘制，无法配样式，这里改成自绘 listbox。
   保留 listbox / option 语义与键盘操作，行为对齐原来的 select。 */
export default function SourcePicker({ sources, value, onChange, label, allTitle, allHint, disabled = false, variant = "composer" }: {
  sources: Source[];
  value: string;
  onChange(id: string): void;
  label: string;
  allTitle: string;
  allHint: string;
  disabled?: boolean;
  variant?: "composer" | "filter";
}) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const listId = useId();

  const options = [{ id: "", title: allTitle, edition: allHint }, ...sources];
  const current = options.find(option => option.id === value) || options[0];

  const choose = (id: string) => { onChange(id); setOpen(false); trigger.current?.focus(); };

  useEffect(() => {
    if (!open) return;
    setActive(Math.max(0, options.findIndex(option => option.id === value)));
    const away = (event: MouseEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener("mousedown", away);
    return () => document.removeEventListener("mousedown", away);
  }, [open]);

  useEffect(() => { if (disabled) setOpen(false); }, [disabled]);

  const keys = (event: React.KeyboardEvent) => {
    if (event.key === "Escape") { if (open) { event.preventDefault(); setOpen(false); trigger.current?.focus(); } return; }
    if (!open) {
      if (event.key === "ArrowDown" || event.key === "ArrowUp") { event.preventDefault(); setOpen(true); }
      return;
    }
    if (event.key === "ArrowDown") { event.preventDefault(); setActive(index => Math.min(index + 1, options.length - 1)); }
    else if (event.key === "ArrowUp") { event.preventDefault(); setActive(index => Math.max(index - 1, 0)); }
    else if (event.key === "Home") { event.preventDefault(); setActive(0); }
    else if (event.key === "End") { event.preventDefault(); setActive(options.length - 1); }
    else if (event.key === "Enter" || event.key === " ") { event.preventDefault(); choose(options[active].id); }
  };

  return <div className={`source-picker ${variant === "filter" ? "is-filter" : ""} ${open ? "is-open" : ""}`} ref={root}>
    <button type="button" ref={trigger} className="picker-trigger" disabled={disabled} onKeyDown={keys}
      aria-label={label} aria-haspopup="listbox" aria-expanded={open} aria-controls={open ? listId : undefined}
      onClick={() => setOpen(value => !value)}>
      <BookOpen size={15} />
      <span className="picker-value">{current.title}</span>
      <ChevronDown size={14} className="picker-chevron" />
    </button>
    {open && <div className="picker-menu" role="listbox" id={listId} aria-label={label}>
      <p className="picker-menu-label">{label}</p>
      {options.map((option, index) => <button type="button" key={option.id || "__all"} role="option"
        aria-selected={option.id === value}
        className={`picker-option ${option.id === value ? "is-selected" : ""} ${index === active ? "is-active" : ""}`}
        onMouseEnter={() => setActive(index)} onKeyDown={keys} onClick={() => choose(option.id)}>
        <span className="picker-option-copy"><strong>{option.title}</strong><small>{option.edition}</small></span>
        <Check size={15} className="picker-option-check" />
      </button>)}
    </div>}
  </div>;
}
