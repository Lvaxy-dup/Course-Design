import XCTest

/// 「我的」页（教务真实数据源 + 二级菜单）的端到端验收。
///
/// 全程**不碰真实教务站点**：地址通过 COURSETABLE_JW_BASE_URL 指向 run-uitest.sh 起的
/// 本地假站。这里主要验两件事：
/// 1. 二级菜单结构 + 原生详情 + 没有数据时的体面空态（不白屏）；
/// 2. 「刷新」这条取数链路能结束并给出可读状态（不会一直卡在「读取中…」）。
final class ProfileUITests: XCTestCase {

    private let fakeBase = "http://127.0.0.1:8765"
    /// 第二台假站：地址不同，不会命中上一组用例存进 Keychain 的账号。
    private let cleanBase = "http://127.0.0.1:8766"

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 一级入口 → 二级列表 → 原生详情（无数据时是空态）→ 教务服务的三级。
    func testMenuNavigationShowsNativeDetailAndEmptyState() throws {
        let app = launchApp()
        openProfile(app)
        attach(app, "01-我的-一级入口")

        // 个人信息 → 10 个标签页
        app.buttons["profile-section-personal"].tap()
        XCTAssertTrue(app.buttons["profile-item-p-0"].waitForExistence(timeout: 10), "个人信息二级没出来")
        XCTAssertTrue(app.staticTexts["基本信息"].exists, "缺少「基本信息」")
        XCTAssertTrue(app.staticTexts["学籍信息"].exists, "缺少「学籍信息」")
        XCTAssertTrue(app.staticTexts["联系方式"].exists, "缺少「联系方式」")
        attach(app, "02-个人信息-二级")

        // 基本信息 → 原生详情；App 是刚装的，缓存为空 → 应该是空态而不是白屏
        app.buttons["profile-item-p-0"].tap()
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts, "这一项暂时没有数据", timeout: 10),
            "基本信息没有给出空态"
        )
        attach(app, "03-基本信息-空态")

        // 返回二级、再返回一级
        app.buttons["profile-back"].tap()
        XCTAssertTrue(app.buttons["profile-item-p-0"].waitForExistence(timeout: 5))
        app.buttons["profile-back"].tap()
        XCTAssertTrue(app.buttons["profile-section-service"].waitForExistence(timeout: 5))

        // 教务服务 → 顶栏 5 组
        app.buttons["profile-section-service"].tap()
        XCTAssertTrue(app.buttons["profile-item-g-q"].waitForExistence(timeout: 5), "教务服务二级没出来")
        XCTAssertTrue(app.staticTexts["信息查询"].exists)
        XCTAssertTrue(app.staticTexts["报名申请"].exists)
        attach(app, "04-教务服务-二级")

        // 信息查询 → 19 项（三级）
        app.buttons["profile-item-g-q"].tap()
        XCTAssertTrue(app.staticTexts["查询个人信息"].waitForExistence(timeout: 5), "信息查询三级没出来")
        attach(app, "05-信息查询-三级")

        // 两次返回回到一级
        app.buttons["profile-back"].tap()
        app.buttons["profile-back"].tap()
        XCTAssertTrue(app.buttons["profile-org"].waitForExistence(timeout: 5), "没回到一级")
    }

    /// App Review 离线演示账号：不访问网络，直接载入示例课表/成绩。
    func testOfflineDemoAccountLoadsData() throws {
        let app = XCUIApplication()
        app.launch()
        let primary = app.buttons["onboarding-primary"]
        XCTAssertTrue(primary.waitForExistence(timeout: 10), "新装引导没有出现")
        primary.tap()
        primary.tap()
        primary.tap()
        XCTAssertTrue(app.staticTexts["jwLoginTitle"].waitForExistence(timeout: 10), "登录页没打开")

        let user = app.textFields["jwLoginUser"]
        user.tap()
        user.typeText("demo")
        let pass = app.secureTextFields["jwLoginPassword"]
        pass.tap()
        pass.typeText("demo1234")
        app.buttons["privacy-login-checkbox"].tap()
        app.buttons["jwLoginSubmit"].tap()

        addUIInterruptionMonitor(withDescription: "通知权限") { alert in
            if alert.buttons["允许"].exists { alert.buttons["允许"].tap(); return true }
            return false
        }
        app.tap()

        XCTAssertTrue(
            app.staticTexts["高等数学"].waitForExistence(timeout: 15),
            "离线演示账号没有载入课表"
        )
    }

    /// 新装引导最后一页点「登录教务」：先等引导淡出，再打开登录 sheet；
    /// 这条用例防止 iPad form sheet 和引导转场同时发生导致卡死。
    func testOnboardingLoginOpensSheet() throws {
        let app = XCUIApplication()
        app.launchEnvironment["COURSETABLE_JW_BASE_URL"] = fakeBase
        app.launch()

        let primary = app.buttons["onboarding-primary"]
        XCTAssertTrue(primary.waitForExistence(timeout: 10), "新装引导没有出现")
        primary.tap()
        primary.tap()
        primary.tap()

        XCTAssertTrue(
            app.staticTexts["jwLoginTitle"].waitForExistence(timeout: 10),
            "引导页点登录后没有打开登录 sheet"
        )
        app.buttons["jwLoginCancel"].tap()
    }

    /// 未登录时**进「我的」就直接看到「登录教务」**，不用先点刷新。
    ///
    /// 先走一遍真实的「退出登录」把缓存/Keychain 清掉，用例与 JwAutoLoginUITests 的先后顺序无关。
    func testLoggedOutShowsLoginEntryWithoutRefresh() throws {
        let app = launchApp()
        openProfile(app)

        let logout = app.buttons["profile-logout"]
        var scrolls = 0
        while !logout.isHittable, scrolls < 8 {
            app.swipeUp()
            scrolls += 1
        }
        XCTAssertTrue(logout.waitForExistence(timeout: 10), "「我的」页没有退出登录入口")
        logout.tap()
        XCTAssertTrue(app.alerts.buttons["退出登录"].waitForExistence(timeout: 5), "退出登录确认框没出来")
        app.alerts.buttons["退出登录"].tap()

        let login = app.buttons["profile-login"]
        XCTAssertTrue(login.waitForExistence(timeout: 10), "未登录时没有直接露出登录入口")
        XCTAssertEqual(login.label, "登录教务", "未登录的按钮文案不对")
        XCTAssertFalse(app.buttons["profile-refresh"].exists, "未登录时不该只给「刷新」")
        attach(app, "06-未登录-登录教务")

        // 点登录入口打开原生协议登录（不再用 WebView 做登录）
        login.tap()
        XCTAssertTrue(app.staticTexts["jwLoginTitle"].waitForExistence(timeout: 10), "没打开协议登录页")
        XCTAssertTrue(app.textFields["jwLoginUser"].exists, "登录页没有账号框")
        attach(app, "07-登录入口打开的原生登录页")
        app.buttons["jwLoginCancel"].tap()
    }

    /// 「我的」页 →「我的课表二维码」：不创建组织也能直接进，二维码含姓名/班级/课表。
    func testProfileTimetableQrWithoutOrg() throws {
        let app = launchApp()
        openProfile(app)

        let entry = app.buttons["profile-qr"]
        XCTAssertTrue(entry.waitForExistence(timeout: 10), "「我的」页没有我的课表二维码入口")
        entry.tap()
        XCTAssertTrue(app.staticTexts["我的课表二维码"].waitForExistence(timeout: 10), "二维码页没打开")

        // 没登录过时姓名/班级为空，填上再检查二维码（不依赖组织）。
        fill(app.textFields["org-self-name"], "Li Si")
        fill(app.textFields["org-self-class"], "Class 2302")

        let size = app.staticTexts["org-qr-size"]
        XCTAssertTrue(size.waitForExistence(timeout: 10), "没创建组织时二维码没有生成")
        XCTAssertTrue(size.label.contains("1800") || size.label.contains("1,800"), "容量提示不对：\(size.label)")
        attach(app, "08-我的课表二维码-未创建组织")
    }

    /// 协议登录 → 课表预览 → 覆盖导入 → 「我的」刷新出假站的个人信息。
    /// 这是阶段 2 的验收链路：iOS 不再用 WebView 登录，刷新也走 :core 的协议客户端。
    func testProtocolLoginThenProfileRefreshShowsData() throws {
        // 用第二台假站：地址与 Keychain 里可能存的 8765 不同，保证从空表单开始。
        let app = launchApp(cleanBase)
        openJwImport(app)
        fillCredentials(app, user: "testuser", password: "fakepass123")

        app.buttons["jwRead"].tap()
        let replace = app.buttons["importReplace"]
        XCTAssertTrue(
            replace.waitForExistence(timeout: 60),
            "协议登录没拿到课表预览，状态：\(app.staticTexts["jwStatus"].label)"
        )
        attach(app, "09-协议登录后课表预览")
        replace.tap()

        tapWhenReady(app, "tab-profile", "「我的」标签")
        let refresh = app.buttons["profile-refresh"]
        XCTAssertTrue(
            refresh.waitForExistence(timeout: 30),
            "「我的」页没有刷新入口，状态：\(app.staticTexts["profile-status"].label)"
        )
        XCTAssertTrue(app.staticTexts["张三"].waitForExistence(timeout: 20), "没有读到假站的个人信息")
        XCTAssertTrue(app.staticTexts["2023000000"].exists, "没有读到假站的学号")

        refresh.tap()
        // 按钮从「读取中…」回到「刷新」才算结束（状态文案成功后是「已同步 · 今天 08:20」）
        let deadline = Date().addingTimeInterval(30)
        while Date() < deadline, refresh.label.contains("读取中") { usleep(300_000) }
        XCTAssertFalse(refresh.label.contains("读取中"), "刷新一直卡在读取中")
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts, "已同步", timeout: 10),
            "刷新后状态不是已同步：\(app.staticTexts["profile-status"].label)"
        )
        XCTAssertTrue(app.staticTexts["张三"].exists, "刷新后个人信息丢了")
        attach(app, "10-我的页刷新成功")
    }

    /// 成绩 / 考试查询回「错误提示」页时，「我的」页要摊开诊断面板：
    /// 错误页原文 / 最终 URL / 状态 / CSRF 是否携带；可复制、可导出诊断包。
    /// 假站 8768 用 --reject-queries 模拟「服务端拒绝」，绝不碰真实站点。
    func testRejectedGradesShowsDiagnosticsAndCanExport() throws {
        let app = launchApp("http://127.0.0.1:8768")
        openJwImport(app)
        fillCredentials(app, user: "testuser", password: "fakepass123")

        app.buttons["jwRead"].tap()
        let replace = app.buttons["importReplace"]
        XCTAssertTrue(
            replace.waitForExistence(timeout: 60),
            "协议登录没拿到课表预览，状态：\(app.staticTexts["jwStatus"].label)"
        )
        replace.tap()

        tapWhenReady(app, "tab-profile", "「我的」标签")
        XCTAssertTrue(
            app.buttons["profile-section-personal"].waitForExistence(timeout: 15),
            "「我的」页没有出来"
        )

        // 「我的」页的失败现场默认收起，先展开。
        let diagnosticsToggle = app.buttons["jwDiagnostics"]
        XCTAssertTrue(diagnosticsToggle.waitForExistence(timeout: 30), "成绩失败后没有诊断入口")
        diagnosticsToggle.tap()
        let text = app.staticTexts["jwDiagnosticsText"]
        XCTAssertTrue(text.waitForExistence(timeout: 30), "成绩失败后没有显示诊断信息")
        XCTAssertTrue(text.label.contains("错误提示"), "诊断里没有错误页原文：\(text.label)")
        XCTAssertTrue(text.label.contains("最终 URL"), "诊断里没有最终 URL：\(text.label)")
        XCTAssertTrue(text.label.contains("HTTP 状态：200"), "诊断里没有状态：\(text.label)")
        XCTAssertTrue(text.label.contains("CSRF"), "诊断里没有 CSRF 是否携带：\(text.label)")
        XCTAssertFalse(text.label.contains("fakepass123"), "诊断里出现了密码")
        XCTAssertFalse(text.label.contains("testuser"), "诊断里出现了账号")
        attach(app, "11-成绩失败诊断面板")

        scrollToHittable(app.buttons["jwDiagnosticsCopy"], app: app)
        app.buttons["jwDiagnosticsCopy"].tap()
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts, "诊断信息已复制", timeout: 8),
            "复制诊断信息没有提示"
        )

        scrollToHittable(app.buttons["jwDiagnosticsExport"], app: app)
        app.buttons["jwDiagnosticsExport"].tap()
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts, "已导出", timeout: 8),
            "导出诊断包没有提示"
        )
        XCTAssertTrue(
            app.buttons["jwDiagnosticsShare"].waitForExistence(timeout: 8),
            "导出后没有分享入口"
        )
        attach(app, "12-诊断包已导出")
    }

    /// 个人信息页也查不了（假站 --empty-profile）时，「我的」页要从课表接口 xsxx 显示
    /// 姓名/学号/班级，不能出现「未获取」。这是 2026-10-18 用户反馈的直接回归。
    func testEmptyProfileStillShowsBasicInfoFromTimetable() throws {
        let app = launchApp("http://127.0.0.1:8770")
        openJwImport(app)
        fillCredentials(app, user: "testuser", password: "fakepass123")

        app.buttons["jwRead"].tap()
        let replace = app.buttons["importReplace"]
        XCTAssertTrue(
            replace.waitForExistence(timeout: 60),
            "协议登录没拿到课表预览，状态：\(app.staticTexts["jwStatus"].label)"
        )
        replace.tap()

        tapWhenReady(app, "tab-profile", "「我的」标签")
        XCTAssertTrue(
            app.staticTexts["测试同学"].waitForExistence(timeout: 30),
            "个人信息页坏了，但没有显示课表接口里的姓名"
        )
        XCTAssertTrue(app.staticTexts["0000000000"].exists, "没有显示学号")
        XCTAssertFalse(app.staticTexts["未获取"].exists, "不该显示「未获取」")
        // 成绩/考试也坏了，诊断入口仍在（默认收起，不抢个人信息的位置）。
        XCTAssertTrue(
            app.descendants(matching: .any)["jwDiagnostics"].exists,
            "失败时诊断入口丢了"
        )
        attach(app, "13-个人信息页坏了仍显示基础资料")
    }

    private func openJwImport(_ app: XCUIApplication) {
        openCurtain(app, timeout: 15)
        tapWhenReady(app, "header-importPdf", "顶栏「导入」", timeout: 15)
        let entry = app.buttons["importFromJw"]
        XCTAssertTrue(entry.waitForExistence(timeout: 15), "导入页没有「教务系统导入」入口")
        entry.tap()
        XCTAssertTrue(app.textFields["jwUrlField"].waitForExistence(timeout: 15), "教务导入页没打开")
    }

    private func fillCredentials(_ app: XCUIApplication, user: String, password: String) {
        let userField = app.textFields["jwUserField"]
        XCTAssertTrue(userField.waitForExistence(timeout: 10))
        userField.tap()
        if let value = userField.value as? String, value != "账号 / 学号", !value.isEmpty {
            userField.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: value.count))
        }
        userField.typeText(user)
        let pass = app.secureTextFields["jwPasswordField"]
        XCTAssertTrue(pass.waitForExistence(timeout: 10))
        pass.tap()
        pass.typeText(password)
    }

    // MARK: - helpers

    private func launchApp(_ base: String = "http://127.0.0.1:8765") -> XCUIApplication {
        let app = XCUIApplication.courseTable()
        // 指向本地假站：UI 测试绝不碰真实教务系统
        app.launchEnvironment["COURSETABLE_JW_BASE_URL"] = base
        app.launch()
        return app
    }

    private func openProfile(_ app: XCUIApplication) {
        tapWhenReady(app, "tab-profile", "「我的」标签")
        XCTAssertTrue(
            app.buttons["profile-section-personal"].waitForExistence(timeout: 15),
            "「我的」页没有出来"
        )
    }

    /// 覆盖输入框内容（先删掉可能残留的旧值），回车收键盘。
    private func fill(_ field: XCUIElement, _ text: String) {
        XCTAssertTrue(field.waitForExistence(timeout: 10), "输入框没出现")
        field.tap()
        if let value = field.value as? String, !value.isEmpty {
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: value.count))
        }
        field.typeText(text)
        field.typeText("\n")
    }

    /// 诊断正文最多 2000 字，按钮可能在屏幕外：先滑到可点位置再点。
    private func scrollToHittable(_ element: XCUIElement, app: XCUIApplication, maxSwipes: Int = 8) {
        // 诊断正文本身是一个 ScrollView；用最外层 ScrollView 滚页面，别滚进正文里。
        let scroller = app.scrollViews.firstMatch
        var swipes = 0
        while !element.isHittable && swipes < maxSwipes {
            if scroller.exists { scroller.swipeUp() } else { app.swipeUp() }
            swipes += 1
        }
        XCTAssertTrue(element.isHittable, "滚动后仍点不到诊断按钮")
    }

    private func waitForLabelContaining(_ texts: XCUIElementQuery, _ text: String, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            for element in texts.allElementsBoundByIndex where element.label.contains(text) {
                return true
            }
            usleep(300_000)
        }
        return false
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
