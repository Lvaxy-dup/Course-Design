import SwiftUI

/// 原生排版常用 Markdown 块。保留代码/表格，不执行 HTML，不下载远程图片。
struct HBMarkdown: View {
    let text: String
    let citations: [HBCitation]
    var onCitation: (HBCitation) -> Void

    private struct Block: Identifiable, Equatable {
        let id: Int
        let kind: String
        let value: String
        var rows: [[String]] = []
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ForEach(blocks) { block in
                RenderedBlock(block: block, citations: citations).equatable()
            }
        }
        .textSelection(.enabled)
        .environment(\.openURL, OpenURLAction { url in
            if url.scheme == "handbook-citation", let source = citations.first(where: { $0.id.lowercased() == url.host?.lowercased() }) {
                onCitation(source); return .handled
            }
            return ["https", "http"].contains(url.scheme?.lowercased() ?? "") ? .systemAction : .discarded
        })
    }

    /// 流式追加只重新排版有变化的段落，已完成的表格、引用和标题复用原视图。
    private struct RenderedBlock: View, Equatable {
        let block: Block
        let citations: [HBCitation]
        @Environment(\.colorScheme) private var scheme
        private var c: HBPalette { HBPalette(dark: scheme == .dark) }

        nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
            lhs.block == rhs.block && lhs.citations == rhs.citations
        }

        var body: some View {
            switch block.kind {
            case "code":
                ScrollView(.horizontal) {
                    Text(block.value).font(.system(.callout, design: .monospaced)).textSelection(.enabled).padding(14)
                }.background(c.soft, in: RoundedRectangle(cornerRadius: 12))
            case "table":
                ScrollView(.horizontal) {
                    let columnCount = block.rows.map(\.count).max() ?? 1
                    Grid(alignment: .topLeading, horizontalSpacing: 0, verticalSpacing: 0) {
                        ForEach(Array(block.rows.enumerated()), id: \.offset) { index, row in
                            GridRow {
                                ForEach(Array(row.enumerated()), id: \.offset) { _, cell in
                                    inline(cell).font(index == 0 ? .subheadline.bold() : .subheadline)
                                        .frame(minWidth: 120, maxWidth: 220, alignment: .leading).padding(12)
                                        .background(index == 0 ? c.soft : c.surface)
                                }
                            }
                            if index < block.rows.count - 1 { Divider().gridCellColumns(columnCount) }
                        }
                    }
                }.clipShape(RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(c.line, lineWidth: 1))
            case "heading": inline(block.value).font(.system(.title3, design: .serif).weight(.semibold)).padding(.top, 5)
            case "quote":
                HStack(alignment: .top, spacing: 12) {
                    RoundedRectangle(cornerRadius: 2).fill(c.accent).frame(width: 3)
                    inline(block.value).font(.body).frame(maxWidth: .infinity, alignment: .leading)
                }.fixedSize(horizontal: false, vertical: true).padding(14).background(c.soft, in: RoundedRectangle(cornerRadius: 12))
            case "rule": Divider().overlay(c.line)
            default: inline(block.value).font(.body).lineSpacing(6).frame(maxWidth: .infinity, alignment: .leading)
            }
        }

        private func inline(_ source: String) -> Text {
            var value = source
            for citation in citations {
                value = value.replacingOccurrences(of: "[[\(citation.id)]]", with: "[\(citation.id.replacingOccurrences(of: "S", with: ""))](handbook-citation://\(citation.id))")
            }
            let parsed = try? AttributedString(markdown: value, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))
            return parsed.map { Text($0) } ?? Text(value)
        }
    }

    private var blocks: [Block] {
        let lines = text.components(separatedBy: .newlines)
        var result: [Block] = []; var index = 0
        func add(_ kind: String, _ value: String, rows: [[String]] = []) { result.append(Block(id: result.count, kind: kind, value: value, rows: rows)) }
        while index < lines.count {
            let line = lines[index]; let trimmed = line.trimmingCharacters(in: .whitespaces)
            if trimmed.isEmpty { index += 1; continue }
            if trimmed.hasPrefix("```") {
                index += 1; var code: [String] = []
                while index < lines.count && !lines[index].trimmingCharacters(in: .whitespaces).hasPrefix("```") { code.append(lines[index]); index += 1 }
                add("code", code.joined(separator: "\n")); if index < lines.count { index += 1 }; continue
            }
            if index + 1 < lines.count && trimmed.contains("|") && tableSeparator(lines[index + 1]) {
                var rows = [cells(trimmed)]; index += 2
                while index < lines.count && lines[index].contains("|") && !lines[index].trimmingCharacters(in: .whitespaces).isEmpty {
                    rows.append(cells(lines[index])); index += 1
                }
                add("table", "", rows: rows); continue
            }
            if trimmed.hasPrefix("#") { add("heading", trimmed.drop(while: { $0 == "#" || $0 == " " }).description) }
            else if trimmed.hasPrefix(">") { add("quote", String(trimmed.dropFirst()).trimmingCharacters(in: .whitespaces)) }
            else if ["---", "***", "___"].contains(trimmed) { add("rule", "") }
            else { add("paragraph", trimmed.hasPrefix("- ") || trimmed.hasPrefix("* ") ? "• " + trimmed.dropFirst(2) : line) }
            index += 1
        }
        return result
    }

    private func cells(_ row: String) -> [String] {
        let marker = "\u{E000}"
        var parts = row.replacingOccurrences(of: "\\|", with: marker).split(separator: "|", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: marker, with: "|") }
        if parts.first == "" { parts.removeFirst() }; if parts.last == "" { parts.removeLast() }
        return parts
    }
    private func tableSeparator(_ row: String) -> Bool { cells(row).allSatisfy { cell in cell.contains("---") && cell.allSatisfy { "-: ".contains($0) } } }
}
