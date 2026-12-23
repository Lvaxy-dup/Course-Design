import SharedCore
import SwiftUI
import UIKit

/// 教务失败的「诊断信息」面板（和安卓 JwDiagnosticsPanel 同一份内容）。
///
/// 内容由 :core 的 JwDiagnostics 生成：最终 URL / HTTP 状态 / 重定向链 / 本次完整参数 /
/// 是否带 CSRF / 响应体前 2000 字。可以复制，也可以导出 txt 再分享出去。
/// 默认由调用方展开（失败时立刻能看到现场）。
struct JwDiagnosticsView: View {

    let text: String
    @Binding var isExpanded: Bool
    var onStatus: ((String) -> Void)?
    let bundleText: () -> String

    @Environment(\.colorScheme) private var scheme
    @State private var exportedURL: URL?
    @State private var localStatus = ""

    init(
        text: String,
        isExpanded: Binding<Bool>,
        onStatus: ((String) -> Void)? = nil,
        bundleText: @escaping () -> String
    ) {
        self.text = text
        self._isExpanded = isExpanded
        self.onStatus = onStatus
        self.bundleText = bundleText
    }

    var body: some View {
        DisclosureGroup(isExpanded: $isExpanded) {
            VStack(alignment: .leading, spacing: 8) {
                // 按钮放正文上方：正文最多 2000 字，不能把复制/导出顶到屏幕外。
                HStack(spacing: 14) {
                    Button {
                        UIPasteboard.general.string = text
                        report("诊断信息已复制")
                    } label: {
                        Label("复制诊断信息", systemImage: "doc.on.doc").font(.footnote)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(Color.ctSecondary)
                    .disabled(text.isEmpty)
                    .accessibilityIdentifier("jwDiagnosticsCopy")

                    Button(action: export) {
                        Label("导出诊断包", systemImage: "square.and.arrow.up").font(.footnote)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(Color.ctSecondary)
                    .accessibilityIdentifier("jwDiagnosticsExport")
                }

                // 正文固定高度内滚动，页面本身还能继续滚。
                ScrollView {
                    Text(text.isEmpty ? "还没有诊断信息。" : text)
                        .font(.system(size: 11, design: .monospaced))
                        .foregroundStyle(Color.ctSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)
                        .accessibilityIdentifier("jwDiagnosticsText")
                }
                .frame(maxHeight: 220)
                .padding(8)
                .background(
                    Color.ctSecondary.opacity(0.06),
                    in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous)
                )

                if let exportedURL {
                    ShareLink(item: exportedURL) {
                        Label("分享诊断包", systemImage: "square.and.arrow.up.on.square").font(.footnote)
                    }
                    .accessibilityIdentifier("jwDiagnosticsShare")

                    Text("已导出到「文件 → 我的 iPhone → 徐小助」：" + exportedURL.lastPathComponent)
                        .font(.system(size: 10))
                        .foregroundStyle(Color.ctSecondary)
                }

                if !localStatus.isEmpty {
                    Text(localStatus).font(.caption2).foregroundStyle(Color.ctSecondary)
                }
            }
            .padding(.top, 6)
        } label: {
            Text("诊断信息")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Color.ctSecondary)
                .accessibilityIdentifier("jwDiagnostics")
        }
        .padding(12)
        .background(CT.face(scheme), in: RoundedRectangle(cornerRadius: CT.radiusSm, style: .continuous))
    }

    private func export() {
        guard let url = JwDiagnosticsExport.write(bundleText()) else {
            report("导出失败：没有写入权限")
            return
        }
        exportedURL = url
        report("已导出：" + url.lastPathComponent)
    }

    private func report(_ message: String) {
        localStatus = message
        onStatus?(message)
    }
}
