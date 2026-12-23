import Foundation
import SharedCore
import UIKit

/// 诊断包的落盘与分享。
///
/// iOS 写进 App 的 Documents（Info.plist 已开 UIFileSharingEnabled / LSSupportsOpeningDocumentsInPlace，
/// 「文件 → 我的 iPhone → 徐小助」里能直接看到并转发）。
/// 文件名与内容格式由 :core 的 JwDiagnostics 统一生成，和安卓一致。
enum JwDiagnosticsExport {

    /// 写一份诊断包，返回文件 URL（失败时返回 nil）。
    static func write(_ text: String) -> URL? {
        guard let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else {
            return nil
        }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let name = JwDiagnostics.shared.fileName(nowEpochMs: now)
        let url = dir.appendingPathComponent(name)
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            prune(dir)
            return url
        } catch {
            return nil
        }
    }

    /// 诊断包里有教务页面正文，不无限堆积：Documents 里只留最近 5 份，
    /// 且只删本 App 的 jw_diagnostics_*.txt，绝不碰用户自己放进来的 PDF。
    private static func prune(_ dir: URL) {
        let fm = FileManager.default
        let keys: Set<URLResourceKey> = [.contentModificationDateKey]
        guard let files = try? fm.contentsOfDirectory(
            at: dir,
            includingPropertiesForKeys: Array(keys),
            options: [.skipsHiddenFiles]
        ) else { return }
        let ours = files
            .filter { $0.lastPathComponent.hasPrefix("jw_diagnostics_") && $0.pathExtension == "txt" }
            .sorted { left, right in
                let leftDate = (try? left.resourceValues(forKeys: keys))?.contentModificationDate ?? Date.distantPast
                let rightDate = (try? right.resourceValues(forKeys: keys))?.contentModificationDate ?? Date.distantPast
                return leftDate > rightDate
            }
        for stale in ours.dropFirst(5) {
            try? fm.removeItem(at: stale)
        }
    }

    /// 应用 / 系统版本。**不含账号、手机号、设备标识**。
    static func extraLines() -> [String] {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        let device = UIDevice.current
        return [
            "应用：徐小助 " + version + "（" + build + "）",
            "系统：iOS " + device.systemVersion + " / " + device.model,
        ]
    }

    /// 「导出诊断包」的正文：最近 20 条请求（最新在前）+ 平台信息。
    static func bundleText() -> String {
        JwProtocolSession.shared.client.diagnosticsBundleText(extraLines: extraLines())
    }
}
