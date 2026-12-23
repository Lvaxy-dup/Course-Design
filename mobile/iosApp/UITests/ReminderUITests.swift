import XCTest

/// 上课提醒的端到端验收：设置提前分钟数 → 系统里真的排上了通知。
///
/// 判据是设置页那行 **「已安排 N 条提醒」**，而那个 N 是**回读系统**
/// （`getPendingNotificationRequests`）拿到的，不是我们计划的条数。
///
/// ⚠️ 通知权限只在首次询问。要重跑这个用例得先卸载 App 重置权限：
/// `xcrun simctl uninstall booted me.lovexh.xhagent.course`
final class ReminderUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 权限弹窗（系统进程）——中文/英文都认
    private func answerNotificationPrompt() {
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.buttons["允许"]
        if allow.waitForExistence(timeout: 6) {
            allow.tap()
            return
        }
        // 已经授权过就不会有弹窗，别在这儿白等
        let allowEn = springboard.buttons["Allow"]
        if allowEn.exists { allowEn.tap() }
    }

    func testReminderSchedulesNotifications() throws {
        let app = XCUIApplication.courseTable()
        app.launch()
        // 默认就是「提前 30 分钟」，所以启动就会问权限
        answerNotificationPrompt()

        // 新导航：设置收在顶栏那一行图标里（不再有下拉菜单）
        openSettings(app)
        XCTAssertTrue(app.staticTexts["设置"].waitForExistence(timeout: 10))

        let decrease = app.buttons["reminderDecrease"]
        scrollUntilHittable(app, decrease, "减少提醒分钟")
        // 默认 30 分钟；点 5 次回到 5 分钟
        for _ in 0..<5 { decrease.tap() }
        XCTAssertTrue(app.staticTexts["reminderValue"].label.contains("5"), "没调到 5 分钟")
        attach(app, "01-选了提前5分钟")

        // 等它排完（授权 + 排期 + 回读）
        let count = app.staticTexts["reminderCount"]
        XCTAssertTrue(
            count.waitForExistence(timeout: 20),
            "没有出现「已安排 N 条提醒」（权限被拒？或者是这门课的周次里没有课）"
        )
        attach(app, "02-提醒已排上")

        let scheduled = parseCount(count.label)
        XCTAssertGreaterThan(scheduled, 0, "一条提醒都没排上：\(count.label)")
        XCTAssertLessThanOrEqual(scheduled, 60, "超过 iOS 的 64 条上限就该被截断：\(count.label)")

        // 收尾：恢复成默认的 30 分钟（用例自己改了设置就得改回去，否则不能重复跑）
        let increase = app.buttons["reminderIncrease"]
        scrollUntilHittable(app, increase, "增加提醒分钟")
        for _ in 0..<5 { increase.tap() }
        XCTAssertTrue(app.staticTexts["reminderValue"].label.contains("30"), "没恢复到 30 分钟")
        XCTAssertTrue(app.staticTexts["reminderCount"].waitForExistence(timeout: 20))
    }

    private func parseCount(_ label: String) -> Int {
        let digits = label.filter { $0.isNumber }
        return Int(digits) ?? -1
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
