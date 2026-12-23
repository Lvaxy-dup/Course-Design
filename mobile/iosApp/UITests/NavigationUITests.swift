import XCTest

/// 悬浮胶囊与顶部下拉窗帘的端到端验收。
///
/// 底部标签栏 = 课表 / 助手 / 成绩 / 我的（点按或**按住左右滑**都能切）；
/// 低频页面 = 顶栏那一行图标（课程 / 导入）；**设置已挪进「我的」页**（名片右上角齿轮）。
/// 助手已接入学生手册问答，导航验证使用不依赖网络的历史入口；成绩页 2026-11-07 起是正式页面（未登录时给登录提示）。
/// 本轮只更新旧断言，按用户要求不运行 iOS 测试。
final class NavigationUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 主标签缓存必须同时保留课表周次与「我的 → 设置」路由。
    func testSwitchingTabsPreservesWeekAndProfileRoute() throws {
        let app = XCUIApplication.courseTable()
        app.launch()
        tapWhenReady(app, "nextWeek")
        let week = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "第 [0-9]+ 周")).firstMatch
        XCTAssertTrue(week.waitForExistence(timeout: 5))
        let selectedWeek = week.label

        openSettings(app)
        tapWhenReady(app, "tab-grades")
        tapWhenReady(app, "tab-profile")
        XCTAssertTrue(app.staticTexts["设置"].waitForExistence(timeout: 5), "切标签丢失了设置路由")
        XCTAssertTrue(app.buttons["profile-back"].exists)

        tapWhenReady(app, "tab-timetable")
        XCTAssertEqual(week.label, selectedWeek, "切标签重建了课表，丢失所选周次")
    }

    /// 底部四个标签 + 助手入口 / 成绩页三个页签 + 「我的」的二级入口。
    func testBottomTabsAndScreens() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        for id in ["tab-timetable", "tab-assistant", "tab-grades", "tab-profile"] {
            XCTAssertTrue(app.buttons[id].waitForExistence(timeout: 10), "底部标签栏缺少 \(id)")
        }
        // 课表默认选中
        XCTAssertTrue(app.buttons["tab-timetable"].isSelected, "课表标签没有处于选中态")
        attach(app, "01-课表")

        tapWhenReady(app, "tab-assistant", "「助手」标签")
        XCTAssertTrue(app.buttons["assistant-history"].waitForExistence(timeout: 5), "助手页缺少历史对话入口")
        XCTAssertTrue(app.buttons["tab-assistant"].isSelected, "切到助手后标签没选中")
        attach(app, "02-学生手册助手")

        tapWhenReady(app, "tab-grades", "「成绩」标签")
        XCTAssertTrue(app.staticTexts["我的学业"].waitForExistence(timeout: 5), "成绩页标题不对")
        for id in ["grades-panel-0", "grades-panel-1", "grades-panel-2"] {
            XCTAssertTrue(app.buttons[id].exists, "成绩页缺少页签 \(id)")
        }

        tapWhenReady(app, "tab-profile", "「我的」标签")
        XCTAssertTrue(
            app.buttons["profile-section-personal"].waitForExistence(timeout: 15),
            "我的页没有二级入口"
        )
        XCTAssertTrue(app.staticTexts["个人信息"].exists, "我的页缺少「个人信息」入口")
        XCTAssertTrue(app.staticTexts["学业"].exists, "我的页缺少「学业」入口")
        XCTAssertTrue(app.staticTexts["教务服务"].exists, "我的页缺少「教务服务」入口")
        attach(app, "03-我的")

        // 回课表，别把状态留给用户
        tapWhenReady(app, "tab-timetable", "「课表」标签")
        XCTAssertTrue(app.staticTexts["08:00"].waitForExistence(timeout: 10), "没切回课表")
    }

    /// 顶栏默认**完全隐藏**；下拉拉出窗帘后，里面是「课程 / 导入」两个图标，点了照常切页。
    func testHeaderActions() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 默认态：没有常驻顶栏，图标一个都看不见
        XCTAssertFalse(app.buttons["header-courses"].exists, "默认不该有常驻顶栏图标")
        XCTAssertFalse(app.buttons["header-importPdf"].exists, "默认不该有常驻顶栏图标")
        attach(app, "04-默认无顶栏")

        // 下拉 → 面板里两个图标都在、可点
        openCurtain(app)
        XCTAssertTrue(app.buttons["header-courses"].isHittable, "顶栏没有「课程」图标")
        XCTAssertTrue(app.buttons["header-importPdf"].isHittable, "顶栏没有「导入」图标")
        // 设置已从顶栏挪到「我的」页，顶栏不该再有它
        XCTAssertFalse(app.buttons["header-settings"].exists, "设置不该再占顶栏位置")
        attach(app, "05-下拉面板")

        app.buttons["header-courses"].tap()
        XCTAssertTrue(app.buttons["addCourse"].waitForExistence(timeout: 10), "没切到课程页")
        XCTAssertTrue(app.buttons["tab-timetable"].isSelected, "课程是课表的子页，底栏应高亮课表")

        // 切页后窗帘自动收起；再拉一次点「导入」
        openCurtain(app)
        app.buttons["header-importPdf"].tap()
        XCTAssertTrue(app.buttons["importFromPdf"].firstMatch.waitForExistence(timeout: 10), "没切到导入页")
        XCTAssertTrue(app.buttons["tab-timetable"].isSelected, "导入是课表的子页，底栏应高亮课表")

        // 设置：我的 → 名片右上角齿轮
        openSettings(app)
        attach(app, "06-我的页进设置")

        // 在「我的 / 设置」时课表标签不选中
        XCTAssertFalse(app.buttons["tab-timetable"].isSelected, "在「我的」时课表标签不该是选中态")
    }

    /// 「小工具」里能打开舍友呼噜分贝仪。
    func testToolsOpensSnoreMeter() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        tapWhenReady(app, "tab-tools")
        let snore = app.buttons["tool-snore"]
        XCTAssertTrue(snore.waitForExistence(timeout: 10), "小工具页没有呼噜分贝仪入口")
        snore.tap()
        XCTAssertTrue(
            app.staticTexts["舍友呼噜分贝仪"].waitForExistence(timeout: 10),
            "没打开分贝仪"
        )
        XCTAssertTrue(app.buttons["返回小工具"].exists, "分贝仪页没有返回按钮")
        app.terminate()
    }

    /// 「我的」头像可点，弹出「从相册选择」菜单。
    func testProfileAvatarEntry() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        tapWhenReady(app, "tab-profile")
        let avatar = app.buttons["profile-avatar"]
        XCTAssertTrue(avatar.waitForExistence(timeout: 10), "我的页没有可点的头像")
        avatar.tap()
        XCTAssertTrue(
            app.buttons["从相册选择"].waitForExistence(timeout: 5),
            "头像菜单里没有「从相册选择」"
        )
        app.terminate()
    }

    /// 按住标签左右滑也能切页（和安卓「底部标签栏支持按住滑动切页」一致）。
    func testPressAndDragBetweenTabs() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        XCTAssertTrue(app.buttons["tab-timetable"].waitForExistence(timeout: 10))
        // 按住「课表」向右滑到「助手」
        app.buttons["tab-timetable"].press(forDuration: 0.2, thenDragTo: app.buttons["tab-assistant"])
        XCTAssertTrue(
            app.buttons["assistant-history"].waitForExistence(timeout: 5),
            "按住滑动没有切到助手页"
        )
        XCTAssertTrue(app.buttons["tab-assistant"].isSelected, "按住滑动切到的不是助手页")
        attach(app, "05-按住滑动到助手")

        // 再按住「助手」向左滑回「课表」
        app.buttons["tab-assistant"].press(forDuration: 0.2, thenDragTo: app.buttons["tab-timetable"])
        XCTAssertTrue(app.staticTexts["08:00"].waitForExistence(timeout: 10), "按住滑动没切回课表")
    }

    /// 课表横滑翻周：跟手拖动，松手过阈值就落到相邻周；再反向滑回。
    func testWeekSwipeFollowsFingerAndSettles() throws {
        let app = XCUIApplication.courseTable()
        app.launch()
        XCTAssertTrue(app.buttons["nextWeek"].waitForExistence(timeout: 10))

        let week = app.staticTexts.matching(NSPredicate(format: "label MATCHES %@", "第 [0-9]+ 周")).firstMatch
        XCTAssertTrue(week.waitForExistence(timeout: 5), "找不到周次标题")
        let before = week.label

        // 从右往左慢速拖过网格中部：录屏里能看到跟手的中间帧。
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.86, dy: 0.48))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.14, dy: 0.48))
        start.press(forDuration: 0.25, thenDragTo: end)
        // 松手后有 260ms 的落位动画，周次在动画结束才换；等它出现。
        expectation(for: NSPredicate(format: "label != %@", before), evaluatedWith: week)
        waitForExpectations(timeout: 5)
        XCTAssertNotEqual(week.label, before, "左滑后没有切到下一周")

        // 再从往右滑回原来那一周
        let backStart = app.coordinate(withNormalizedOffset: CGVector(dx: 0.14, dy: 0.48))
        let backEnd = app.coordinate(withNormalizedOffset: CGVector(dx: 0.86, dy: 0.48))
        backStart.press(forDuration: 0.25, thenDragTo: backEnd)
        expectation(for: NSPredicate(format: "label == %@", before), evaluatedWith: week)
        waitForExpectations(timeout: 5)
        XCTAssertEqual(week.label, before, "右滑后没有回到原来那一周")
    }

    /// 顶栏**默认完全隐藏**（连图标都没有）；顶部下拉拉出窗帘：
    /// 左边「徐小助 + 问候语」，右边「课程 / 导入」；点面板空白处收起。
    func testGreetingHiddenUntilPulledDown() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        XCTAssertFalse(app.buttons["header-courses"].exists, "默认不该有常驻顶栏图标")
        XCTAssertFalse(app.staticTexts["greeting"].exists, "默认不该有问候语")
        attach(app, "06-默认无顶栏-卡片贴状态栏")

        // 下拉拉出窗帘
        openCurtain(app)
        XCTAssertTrue(app.staticTexts["greeting"].waitForExistence(timeout: 5), "下拉没有露出问候语")
        XCTAssertTrue(app.buttons["header-courses"].isHittable, "面板里没有「课程」")
        XCTAssertTrue(app.buttons["header-importPdf"].isHittable, "面板里没有「导入」")
        attach(app, "07-下拉露出问候语和图标")

        // 点面板空白处（问候语那一块）收起
        app.staticTexts["greeting"].tap()
        let gone = NSPredicate(format: "exists == false")
        expectation(for: gone, evaluatedWith: app.staticTexts["greeting"])
        waitForExpectations(timeout: 5)
        // 收起后必须完全复位：卡片回到原位、没有常驻顶栏。
        attach(app, "08-收起后复位")

        // 再拉出来，点「导入」能跳转（图标功能没变）
        openCurtain(app)
        app.buttons["header-importPdf"].tap()
        XCTAssertTrue(
            app.buttons["importFromPdf"].firstMatch.waitForExistence(timeout: 10),
            "面板里的「导入」图标不能跳转"
        )
    }

    /// 导入 / 课程都是「课表」的子页：页内返回箭头回课表，底栏一直高亮课表。
    /// （安卓的系统返回链路也用同一套路由，见 HANDOFF 第 51.8 节。）
    func testImportAndCoursesReturnToTimetable() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 导入子页 → 返回课表
        openCurtain(app)
        app.buttons["header-importPdf"].tap()
        XCTAssertTrue(app.buttons["importFromPdf"].firstMatch.waitForExistence(timeout: 10), "没进导入页")
        XCTAssertTrue(app.buttons["tab-timetable"].isSelected, "导入页底栏应高亮课表")
        attach(app, "09-导入页（课表子页）")
        app.buttons["subpage-back"].tap()
        XCTAssertTrue(app.staticTexts["08:00"].waitForExistence(timeout: 5), "从导入返回没回到课表")
        attach(app, "10-从导入返回后的课表")

        // 课程子页 → 返回课表
        openCurtain(app)
        app.buttons["header-courses"].tap()
        XCTAssertTrue(app.buttons["addCourse"].waitForExistence(timeout: 10), "没进课程页")
        XCTAssertTrue(app.buttons["tab-timetable"].isSelected, "课程页底栏应高亮课表")
        app.buttons["subpage-back"].tap()
        XCTAssertTrue(app.staticTexts["08:00"].waitForExistence(timeout: 5), "从课程返回没回到课表")
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
