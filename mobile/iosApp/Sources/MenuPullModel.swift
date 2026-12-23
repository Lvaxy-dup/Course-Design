import SwiftUI
import QuartzCore
import SharedCore

/// iOS 侧下拉菜单的驱动：把手指位移喂给 `:core` 的 `MenuPullPhysics`，用 `CADisplayLink` 当帧循环。
///
/// **手感全在 Kotlin 那边**（弹簧积分、速度预测、橡皮筋、松手吸附），和安卓跑的是同一份实现。
/// 这个类只做三件事：喂位移、每帧调一次 `integrate`、把结果发布给界面。
///
/// 为什么不用 `DragGesture` 自带的速度：和安卓那边 `onPreFling` 报 0 是同一类问题——
/// 系统给的速度在「内容已经到顶、没得甩」时不可靠。所以松手时传 null，
/// 让物理层用它自己按位移和时间算出来的速度（指数滑动平均）。
final class MenuPullModel: ObservableObject {

    /// 菜单当前露出多少（pt）。卡片拿它当 `offset`，菜单面板拿它当高度。
    @Published private(set) var pullPx: CGFloat = 0

    /// 逻辑开合状态（松手后的吸附目标）。提示文案和箭头看它。
    @Published private(set) var isOpen = false

    /// 手指累计拉出的位移（没做橡皮筋阻尼）。外壳用它判断「菜单正在接管竖划、内容先别滚」——
    /// 判据和安卓 `onPreScroll` 里的 `physics.rawPx > 0` 一致。
    ///
    /// 为什么不用另外两个：
    /// - `isOpen`：物理层在拖到一半以下时就把它翻成 false 了，可手势还没结束，内容会被提前放开；
    /// - `pullPx`：那是弹簧显示值，程序性收起（点菜单项 / 点提示）时还会动画几百毫秒，
    ///   这段时间会把内容滚动白锁住（实测：切到课表后立刻上滑，网格不动）。
    ///   `rawPx` 在 `animateTo` 里是**立刻**归零的。
    @Published private(set) var rawPx: CGFloat = 0

    /// 菜单满开高度（pt）。
    let fullHeight: CGFloat

    /// 系统「减少动态效果」：程序性开合直接跳过去，不跑弹簧。
    /// 跟手拖动仍然走物理层（那是用户自己手指的运动）。
    var reduceMotion = false

    private let physics: MenuPullPhysics
    private var link: CADisplayLink?
    private var lastTimestamp: CFTimeInterval = 0
    private var lastTranslation: CGFloat = 0
    private var tracking = false

    func track(translation: CGFloat, atTop: Bool) {
        let delta = translation - lastTranslation
        lastTranslation = translation
        drag(deltaY: delta, atTop: atTop)
    }

    func endTracking() {
        lastTranslation = 0
        guard tracking else { return }
        tracking = false
        release()
    }

    init(fullHeight: CGFloat) {
        self.fullHeight = fullHeight
        self.physics = MenuPullPhysics(fullHeightPx: Float(fullHeight))
    }

    /// 已经拉出的比例（0..1）。用物理层的「手指位移」算，不用弹簧的显示值——
    /// 弹簧有几十毫秒滞后，拿它判断「拖过没过一半」会慢半拍。
    var progress: CGFloat { CGFloat(physics.progress) }

    /// 手指动了。
    ///
    /// - Parameters:
    ///   - deltaY: 这一步的竖直位移（正数是往下）
    ///   - atTop: 内容是不是已经滚到顶。没到顶时**下拉只滚内容**，
    ///            菜单不动——和安卓那边 nestedScroll 的语义一致。
    func drag(deltaY: CGFloat, atTop: Bool) {
        guard deltaY != 0 else { return }
        if deltaY > 0 {
            // 往下拉：只有内容已经到顶才轮到菜单
            guard atTop else { return }
        } else {
            // 往上收：菜单没露出来就别抢内容的上滑
            guard physics.rawPx > 0 else { return }
        }
        tracking = true
        physics.dragBy(deltaY: Float(deltaY))
        sync()
        ensureLoop()
    }

    /// 松手：按「拖过没过一半 + 甩动速度」吸附到开或合。
    func release() {
        if reduceMotion {
            physics.snapTo(open: physics.progress >= 0.5)
            sync()
            return
        }
        physics.settle(velocityY: nil)
        sync()
        ensureLoop()
    }

    /// 展开 / 收起（点面板 / 点图标 / 点内容区都走这里）。
    func setOpen(_ open: Bool) {
        lastTranslation = 0
        if !tracking && link == nil && open == isOpen && pullPx == (open ? fullHeight : 0) { return }
        tracking = false
        if reduceMotion {
            physics.snapTo(open: open)
            sync()
            return
        }
        physics.animateTo(open: open)
        sync()
        ensureLoop()
    }

    func toggle() { setOpen(!isOpen) }

    // MARK: - 帧循环

    private func sync() {
        let offset = CGFloat(physics.offsetPx)
        let raw = CGFloat(physics.rawPx)
        let open = physics.isOpen
        if pullPx != offset { pullPx = offset }
        if rawPx != raw { rawPx = raw }
        if isOpen != open { isOpen = open }
    }

    /// 唯一的帧循环：积分到静止就自己停掉，不拖的时候没有帧回调（省电，也和安卓一致）。
    private func ensureLoop() {
        guard link == nil else { return }
        lastTimestamp = 0
        let newLink = CADisplayLink(target: self, selector: #selector(tick(_:)))
        newLink.preferredFrameRateRange = CAFrameRateRange(minimum: 80, maximum: 120, preferred: 120)
        newLink.add(to: .main, forMode: .common)
        link = newLink
    }

    @objc private func tick(_ sender: CADisplayLink) {
        if lastTimestamp == 0 {
            lastTimestamp = sender.timestamp
            return
        }
        let dt = sender.timestamp - lastTimestamp
        lastTimestamp = sender.timestamp
        let settled = physics.integrate(dtSeconds: dt)
        sync()
        if settled {
            sender.invalidate()
            link = nil
        }
    }
}
