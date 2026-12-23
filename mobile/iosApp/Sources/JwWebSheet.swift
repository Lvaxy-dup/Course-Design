import SwiftUI
import WebKit
import SharedCore

/// 「我的」页里「在教务页打开」的网页页。
///
/// 这里**只做只读浏览**：不自动点击、不提交表单。打开前把 :core 协议会话里的
/// Cookie 同步进 WKWebView，所以菜单页不会因为「网页没有登录态」又弹登录页。
struct JwWebSheet: View {
    let title: String
    let url: String

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button("关闭") { dismiss() }
                    .accessibilityIdentifier("jwWebClose")
                Spacer(minLength: 0)
                Text(title.isEmpty ? "教务系统" : title)
                    .font(.headline)
                    .lineLimit(1)
                Spacer(minLength: 0)
                // 占位，让标题真正居中
                Text("关闭").opacity(0).accessibilityHidden(true)
            }
            .font(.subheadline)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)

            Divider()

            JwSimpleWebView(urlString: url)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.white)
        }
        .background(CT.base(scheme).ignoresSafeArea())
    }
}

/// 一个只负责显示网页的 WKWebView。
///
/// 加载前先从 :core 协议客户端取当前会话的 Cookie，塞进 WKWebsiteDataStore；
/// 之后完全交给网页自己，不再插入任何脚本。
struct JwSimpleWebView: UIViewRepresentable {
    let urlString: String

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .default()
        let webView = WKWebView(frame: .zero, configuration: configuration)
        guard let url = URL(string: urlString) else { return webView }

        let base = JwProtocolSession.shared.baseUrl
        let saved = JwProtocolSession.shared.savedCredentials(for: base)
        JwProtocolSession.shared.client.browserCookies(
            baseUrl: base,
            path: url.absoluteString,
            saved: saved,
            recovery: nil
        ) { pairs, _ in
            let cookieStore = configuration.websiteDataStore.httpCookieStore
            let group = DispatchGroup()
            for pair in pairs ?? [] {
                guard let header = pair.second as? String else { continue }
                HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": header], for: url)
                    .forEach { cookie in
                        group.enter()
                        cookieStore.setCookie(cookie) { group.leave() }
                    }
            }
            group.notify(queue: .main) {
                webView.load(URLRequest(url: url))
            }
        }
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) { }
}
