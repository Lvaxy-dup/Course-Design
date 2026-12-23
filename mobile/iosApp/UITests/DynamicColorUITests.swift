import XCTest

/// 主题取色（动态取色）的端到端验收。
///
/// 判据用的是**当前页面的强调色**：底部标签栏选中项、今天那一列、以及顶栏当前页图标
/// 都跟着 accent 走，开/关动态取色各截一张，两张图的这些位置必须不一样
/// （真伪由外部脚本比色确认）。
///
/// 依赖模拟器相册里有图：`xcrun simctl addmedia booted /tmp/ct-bg-test.png`。
final class DynamicColorUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testDynamicColorFollowsBackground() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // ---- 1. 先设一张背景图（动态取色只在有背景图时可用）----
        // 新导航：设置收在顶栏那一行图标里（不再有下拉菜单）
        openSettings(app)
        XCTAssertTrue(app.staticTexts["设置"].waitForExistence(timeout: 10))
        openPersonalization(app)

        let pick = app.buttons["pickBackground"]
        scrollUntilHittable(app, pick)
        // 坐标点：直接 .tap() 会触发 XCUITest 的「滚动到可见」，那一下会被手势吃掉
        pick.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()

        let photo = app.images.matching(identifier: "PXGGridLayout-Info").firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: 20), "相册选择器没出现")
        photo.tap()
        XCTAssertTrue(
            app.staticTexts["已设置，铺在课表下面"].waitForExistence(timeout: 15),
            "背景图没设上"
        )

        // 开关此时应当可用。**显式置为开**：不能依赖「默认值」——
        // 这个用例自己会把开关关掉，不置位的话第二次跑就失败（踩过）。
        let toggle = app.switches["dynamicColor"]
        scrollUntilHittable(app, toggle)
        XCTAssertTrue(app.staticTexts["从课表背景图里取主题色"].exists, "取色说明不对")
        if toggle.value as? String != "1" {
            toggle.tap()
        }
        XCTAssertEqual(toggle.value as? String, "1", "动态取色没能打开")

        // ---- 2. 开着截一张（等后台解码 + 取色）----
        sleep(3)
        tapWhenReady(app, "tab-timetable", "「课表」标签")
        XCTAssertTrue(app.staticTexts["08:00"].waitForExistence(timeout: 10), "没切回课表")
        attach(app, "01-动态取色开")

        // ---- 3. 关掉再截一张 ----
        openSettings(app)
        openPersonalization(app)
        scrollUntilHittable(app, toggle)
        toggle.tap()
        XCTAssertEqual(toggle.value as? String, "0", "开关没关掉")
        sleep(1)
        tapWhenReady(app, "tab-timetable", "「课表」标签")
        attach(app, "02-动态取色关")

        // ---- 4. 收尾：开关恢复成默认（开），再清掉背景图 ----
        openSettings(app)
        openPersonalization(app)
        scrollUntilHittable(app, toggle)
        if toggle.value as? String != "1" {
            toggle.tap()
        }
        let clear = app.buttons["clearBackground"]
        scrollUntilHittable(app, clear)
        clear.tap()
        XCTAssertTrue(
            app.staticTexts["选一张图片铺在课表下面"].waitForExistence(timeout: 10),
            "清除背景图失败"
        )
    }

    /// 滚到元素可点，**而且不贴着屏幕底边**。
    ///
    /// 只判 isHittable 不够：按钮贴在屏幕最下沿时（实测「清除」在 y=841.7、屏高 852）
    /// isHittable 为真，但 tap 落在家指示条那一带、根本不生效。
    private func scrollUntilHittable(_ app: XCUIApplication, _ element: XCUIElement, _ what: String = "元素") {
        let safeBottom = app.frame.maxY - 40
        var attempts = 0
        while attempts < 8 {
            if element.exists, element.isHittable, element.frame.maxY < safeBottom { return }
            app.swipeUp()
            attempts += 1
        }
        XCTAssertTrue(element.isHittable, "\(what)没能滚到合适的位置")
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
