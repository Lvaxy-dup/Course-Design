import XCTest

/// 设置里的「个性化」内容（外观 / 主界面 / 背景 / 格子 / 课程色）都收进了二级页，
/// 这些 helper 给几个 UI 测试类共用。

/// 进「设置 → 外观与个性化」二级页。已经在二级页时直接返回
/// （切页回来 @State 可能还在，重复点入口会找不到）。
func openPersonalization(_ app: XCUIApplication) {
    if app.buttons["backToSettings"].exists { return }
    // 新导航会保留滚动位置。先点状态栏回到顶部；这比 swipeDown 稳——
    // 在顶部往下滑会拉起下拉窗帘，反而把设置页盖住。
    let status = app.statusBars.firstMatch
    if status.exists { status.tap(); usleep(500_000) }

    let entry = app.buttons["openPersonalization"]
    let safeBottom = app.frame.maxY - 80
    // 新导航会保留设置页的滚动位置：入口可能在上方（已经滚下去），也可能在下方。
    var attempts = 0
    while attempts < 12 {
        if entry.exists, entry.isHittable, entry.frame.maxY < safeBottom { break }
        if entry.exists, entry.frame.midY > app.frame.midY {
            app.swipeUp()
        } else {
            app.swipeDown()
        }
        attempts += 1
    }
    XCTAssertTrue(entry.exists && entry.isHittable, "设置页里找不到「外观与个性化」入口")

    entry.tap()
    if !app.buttons["backToSettings"].waitForExistence(timeout: 4) {
        // 偶尔第一下点击被转场/胶囊吃掉；滚到入口再点一次。
        var retry = 0
        while retry < 3, !(entry.exists && entry.isHittable) {
            app.swipeDown()
            retry += 1
        }
        if entry.exists { entry.tap() }
    }
    XCTAssertTrue(app.buttons["backToSettings"].waitForExistence(timeout: 10), "个性化二级页没打开")
}

/// 打开设置页：设置入口已经不在顶栏（2026-10-16 挪到了「我的」页名片右上角的齿轮）。
func openSettings(_ app: XCUIApplication) {
    tapWhenReady(app, "tab-profile", "「我的」标签")

    // 新导航切回「我的」会保留路由和滚动位置：可能已经在设置/个性化页，
    // 也可能停在「我的」页下方，齿轮在屏幕外。先处理这两种情况再找入口。
    if app.staticTexts["设置"].waitForExistence(timeout: 1) {
        return
    }
    if app.buttons["backToSettings"].exists {
        app.buttons["backToSettings"].tap()
        return
    }
    // 组织详情等其它二级页：连续返回，直到回到「我的」根页。
    var backAttempts = 0
    while backAttempts < 4, app.buttons["profile-back"].exists, !app.staticTexts["设置"].exists {
        app.buttons["profile-back"].tap()
        backAttempts += 1
    }
    if app.staticTexts["设置"].exists {
        return
    }

    let status = app.statusBars.firstMatch
    if status.exists { status.tap() }
    let gear = app.buttons["profile-settings"]
    var attempts = 0
    while attempts < 8, !(gear.exists && gear.isHittable) {
        app.swipeDown()
        attempts += 1
    }
    tapWhenReady(app, "profile-settings", "「我的」页的设置入口", timeout: 15)
    XCTAssertTrue(app.staticTexts["设置"].waitForExistence(timeout: 10), "没进设置页")
}

/// 等一个按钮出现再点（新导航的顶栏图标 / 底部标签在 App 启动后需要一点时间才上树）。
func tapWhenReady(_ app: XCUIApplication, _ id: String, _ what: String? = nil, timeout: TimeInterval = 10) {
    let element = app.buttons[id]
    XCTAssertTrue(element.waitForExistence(timeout: timeout), "找不到\(what ?? id)")
    element.tap()
}

/// 顶栏默认**完全隐藏**：图标收在下拉窗帘里。先下拉拉出面板，再点里面的图标。
///
/// 面板满开 64pt，拉过一半就吸附展开；这里从内容区顶部中间往下拖。
func openCurtain(_ app: XCUIApplication, timeout: TimeInterval = 10) {
    if app.buttons["header-courses"].isHittable { return }
    // 新导航里顶部是周次/子页标题，先从上往下拉；
    // 如果起始点落在标题栏里没被内容手势接住，再从内容区往下拉一次。
    for startY in [0.10, 0.22] as [CGFloat] {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: startY))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: startY + 0.18))
        start.press(forDuration: 0.05, thenDragTo: end)
        if app.buttons["header-courses"].waitForExistence(timeout: 3), app.buttons["header-courses"].isHittable {
            return
        }
    }
    XCTAssertTrue(
        app.buttons["header-courses"].waitForExistence(timeout: timeout),
        "下拉没有拉出顶栏面板（图标仍不可见）"
    )
}

/// 从二级页返回设置主页。
func backToSettings(_ app: XCUIApplication) {
    let back = app.buttons["backToSettings"]
    if !back.exists { return }
    var attempts = 0
    while attempts < 8, !back.isHittable {
        app.swipeDown()
        attempts += 1
    }
    if back.isHittable { back.tap() }
}

extension XCUIApplication {
    /// 被测 App：带上「跳过新手引导」（HANDOFF 第 107 节），其余用例都从课表开始。
    /// 新写的用例也用它，别直接 `XCUIApplication()`。
    static func courseTable() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments.append("-uiTesting")
        app.launchEnvironment["COURSETABLE_SKIP_ONBOARDING"] = "1"
        app.launchEnvironment["COURSETABLE_DEMO_DATA"] = "1"
        return app
    }
}
