import SwiftUI
import SharedCore

/// 按主页保存滚动位置，保留在树上的隐藏页面不会覆盖当前页。
final class ScrollPosition {
    static let shared = ScrollPosition()

    private var offsets: [String: CGFloat] = [:]

    func isAtTop(page: String) -> Bool { (offsets[page] ?? 0) <= 0.5 }

    func report(_ value: CGFloat, page: String) {
        offsets[page] = value
    }
}

/// 放在 ScrollView 内容的**最上面**，干两件事：
/// 把「滚到哪儿了」报给外壳，以及关掉外层 `UIScrollView` 的回弹。
///
/// **为什么不用 GeometryReader + PreferenceKey**（那个更常见的写法）：
/// 实测在这套层级下，那个 0 高度的 `GeometryReader` 不会随滚动重新布局，
/// 上报值**永远是 0** —— 外壳于是永远以为「在顶部」，内容没到顶也能把菜单拉下来。
/// 直接 KVO `contentOffset` 最实在：每一帧都准，也不依赖布局时机。
struct PullableScrollMark: View {
    @Environment(\.primaryTabPageID) private var pageID
    /// 课表左右各预载一周时，只有当前那一周的 ScrollView 可以上报偏移；
    /// 否则预载页的初始 0 会把当前页已经滚下去的位置盖掉（第 28 节的同一个坑）。
    var active: Bool = true

    var body: some View {
        if active {
            ScrollProbe(onOffsetChange: { ScrollPosition.shared.report($0, page: pageID) })
                .frame(height: 0)
        } else {
            Color.clear.frame(height: 0)
        }
    }
}

/// 在视图树里往上找到那个 `UIScrollView`：关掉回弹 + KVO 它的 `contentOffset`。
///
/// 回弹必须关：它会和下拉窗帘**抢同一段位移**（列表自己在弹、窗帘也在动），
/// 关掉之后「顶部的下拉位移全归窗帘」，和安卓那边 nestedScroll 的语义一致。
/// 找不到就算了（最多是回弹还在，不会崩）。
struct ScrollProbe: UIViewRepresentable {
    let onOffsetChange: (CGFloat) -> Void

    func makeUIView(context: Context) -> UIView { Probe(onOffsetChange: onOffsetChange) }

    func updateUIView(_ uiView: UIView, context: Context) {
        (uiView as? Probe)?.reattachIfNeeded()
    }

    final class Probe: UIView {
        private var observation: NSKeyValueObservation?
        /// 正在观察的那个滚动视图（弱引用）。
        private weak var observedScroll: UIScrollView?
        private let onOffsetChange: (CGFloat) -> Void

        init(onOffsetChange: @escaping (CGFloat) -> Void) {
            self.onOffsetChange = onOffsetChange
            super.init(frame: .zero)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) { fatalError("不支持") }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil {
                // 被移出视图树：必须停掉观察。否则上一页那个还活着的 KVO 会把它的旧偏移
                // 写进共享的 ScrollPosition，把新页面的值盖掉。
                observation = nil
                observedScroll = nil
                return
            }
            reattachIfNeeded()
        }

        /// 找到当前最近的祖先 UIScrollView；和正在观察的不是同一个就重挂 KVO + 关回弹。
        func reattachIfNeeded() {
            guard let scroll = findScrollView() else { return }
            guard scroll !== observedScroll else { return }
            observation = nil
            scroll.bounces = false
            observedScroll = scroll
            // SwiftUI 的 ScrollView 可能带 contentInsetAdjustment，
            // 用 adjustedContentInset 还原「真·顶部 = 0」
            observation = scroll.observe(\.contentOffset, options: [.initial, .new]) { view, _ in
                self.onOffsetChange(view.contentOffset.y + view.adjustedContentInset.top)
            }
        }

        private func findScrollView() -> UIScrollView? {
            var node: UIView? = superview
            while let current = node {
                if let scroll = current as? UIScrollView { return scroll }
                node = current.superview
            }
            return nil
        }
    }
}
