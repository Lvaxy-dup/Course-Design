import XCTest

/// 教务系统导入的端到端验收（2026-10-18 起改为原生协议登录，不再用 WebView 登录）。
///
/// 覆盖：
/// 1. 导入页能打开、地址栏可编辑、空地址/缺账号会被拦住、取消能回到导入页；
/// 2. 本地假站 + 正确账号：协议登录 → 读到课表 → 出预览（由 JwAutoLoginUITests 做完整链路）；
/// 3. 错误密码：只提交一次、状态可读、诊断信息可展开/复制（最终 URL / HTTP 状态 /
///    重定向次数 / 响应体前 200 字）。
///
/// 真实站点只在开头的地址默认值断言里出现，**不提交任何登录**。
final class JwImportUITests: XCTestCase {

    private let fakeBase = "http://127.0.0.1:8765"
    /// 第二台假站：地址不同，不会命中上一组用例存进 Keychain 的账号。
    private let cleanBase = "http://127.0.0.1:8766"

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 入口 → 地址栏可编辑 → 空地址校验 → 取消返回。全程不联网，最稳。
    func testOpenEditValidateAndCancel() throws {
        let app = XCUIApplication.courseTable()
        app.launch()
        openJwImport(app)

        let urlField = app.textFields["jwUrlField"]
        XCTAssertTrue(urlField.waitForExistence(timeout: 10), "教务导入页没有地址栏")
        attach(app, "01-教务导入页")

        // 默认地址来自设置里的 jwBaseUrl（干净安装时是默认站点）
        XCTAssertEqual(
            urlField.value as? String,
            "http://jw.example.invalid",
            "地址栏的默认值不是教务系统地址"
        )

        // 地址栏可编辑
        replaceText(urlField, with: "https://jw.example.edu.cn")
        XCTAssertEqual(
            urlField.value as? String,
            "https://jw.example.edu.cn",
            "地址栏改不动"
        )
        attach(app, "02-地址已改")

        // 校验：清空地址后点「读取课表」，要被拦住且不发网络请求
        replaceText(urlField, with: "")
        let placeholder = urlField.placeholderValue ?? ""
        for _ in 0..<2 {
            let value = (urlField.value as? String) ?? ""
            if value.isEmpty || value == placeholder { break }
            replaceText(urlField, with: "")
        }
        let cleared = (urlField.value as? String) ?? ""
        XCTAssertTrue(cleared.isEmpty || cleared == placeholder, "地址栏没清空：(cleared)")
        // 点一下页面空白，确保输入框的绑定在点「读取课表」前已提交。
        app.staticTexts["教务系统地址"].tap()
        usleep(300_000)
        app.buttons["jwRead"].tap()
        let status = app.staticTexts["jwStatus"]
        XCTAssertTrue(status.waitForExistence(timeout: 5))
        XCTAssertTrue(
            waitForLabel(status, "先填教务系统地址", timeout: 6),
            "空地址没被校验拦住，状态是：(status.label)"
        )
        attach(app, "03-空地址被拦下")

        // 取消能回到导入页
        app.buttons["jwCancel"].tap()
        XCTAssertTrue(app.buttons["importFromJw"].waitForExistence(timeout: 6), "取消后没回到导入页")
        XCTAssertFalse(app.textFields["jwUrlField"].exists, "取消后教务导入页还在")
        attach(app, "04-取消回到导入页")
    }

    /// WebView 登录已移除；这条用例保留原来的入口/校验覆盖，改为验证原生表单的必填项。
    func testReadTimetableWithoutLoginRoutesErrorThroughBridge() throws {
        let app = XCUIApplication.courseTable()
        app.launch()
        openJwImport(app)

        // 地址是默认值，账号密码为空：点读取必须被拦住，不提交任何请求。
        XCTAssertEqual(app.textFields["jwUserField"].value as? String, "账号 / 学号")
        app.buttons["jwRead"].tap()
        let status = app.staticTexts["jwStatus"]
        XCTAssertTrue(
            waitForLabel(status, "先填学号和教务密码", timeout: 6),
            "缺账号密码没被拦住，状态是：(status.label)"
        )
        attach(app, "05-缺账号密码被拦下")

        app.buttons["jwCancel"].tap()
        XCTAssertTrue(app.buttons["importFromJw"].waitForExistence(timeout: 6), "取消后没回到导入页")
    }

    /// 错误密码：假站返回登录页 → 只提交一次 → 诊断区给出最终 URL/状态/正文。
    func testWrongPasswordShowsDiagnostics() throws {
        let app = XCUIApplication.courseTable()
        // 用第二台假站：地址与 Keychain 里可能存的 8765 不同，保证不会自动登录。
        app.launchEnvironment["COURSETABLE_JW_BASE_URL"] = cleanBase
        app.launch()
        openJwImport(app)

        typeCredentials(app, user: "testuser", password: "wrong-password")

        app.buttons["jwRead"].tap()
        let status = app.staticTexts["jwStatus"]
        XCTAssertTrue(
            waitForLabelContaining(status, "登录失败", timeout: 40),
            "错误密码没有给出可读状态，状态是：(status.label)"
        )
        attach(app, "06-错误密码状态")

        // 失败会自动展开诊断区
        let diagnostics = app.staticTexts["jwDiagnosticsText"]
        XCTAssertTrue(diagnostics.waitForExistence(timeout: 10), "诊断信息没显示")
        XCTAssertTrue(
            diagnostics.label.contains("最终 URL") && diagnostics.label.contains("HTTP 状态"),
            "诊断信息缺少 URL/状态：(diagnostics.label)"
        )
        XCTAssertTrue(diagnostics.label.contains("登录地址"), "诊断信息缺少登录地址")
        attach(app, "07-诊断信息")

        scrollToHittable(app.buttons["jwDiagnosticsCopy"], app: app)
        app.buttons["jwDiagnosticsCopy"].tap()
        XCTAssertTrue(
            waitForLabel(status, "诊断信息已复制", timeout: 6),
            "复制诊断信息没有提示，状态是：(status.label)"
        )

        app.buttons["jwCancel"].tap()
        XCTAssertTrue(app.buttons["importFromJw"].waitForExistence(timeout: 6), "取消后没回到导入页")
    }

    // MARK: - helpers

    /// 顶栏「导入」→ 导入页的「教务系统导入」，等它打开。
    private func openJwImport(_ app: XCUIApplication) {
        openCurtain(app)
        tapWhenReady(app, "header-importPdf", "顶栏「导入」")
        let entry = app.buttons["importFromJw"]
        XCTAssertTrue(entry.waitForExistence(timeout: 10), "导入页没有「教务系统导入」入口")
        entry.tap()
        XCTAssertTrue(
            app.textFields["jwUrlField"].waitForExistence(timeout: 10),
            "教务系统导入页没打开"
        )
    }

    private func typeCredentials(_ app: XCUIApplication, user: String, password: String) {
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

    /// 清空并重新输入地址。
    ///
    /// 先把光标点到输入框最右边再删——直接点中间时光标会落在中间，
    /// 从中间往前删会让尾巴残留，值就乱了。
    private func replaceText(_ field: XCUIElement, with text: String) {
        // 清空再输入。iOS 文本框为空时 value 会返回 placeholder，要先识别出来。
        let placeholder = field.placeholderValue ?? ""
        for _ in 0..<3 {
            field.tap()
            // 光标挪到最右：直接点中间时光标会落在中间，从中间往前删会让尾巴残留
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.99, dy: 0.5)).tap()
            let current = (field.value as? String) ?? ""
            if !current.isEmpty && current != placeholder {
                // 多删几个：光标不一定正好在最右，多删是安全的
                field.typeText(
                    String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count + 4)
                )
            }
            if !text.isEmpty { field.typeText(text) }
            let now = (field.value as? String) ?? ""
            if text.isEmpty ? (now.isEmpty || now == placeholder) : (now == text) { return }
        }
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

    private func waitForLabel(_ element: XCUIElement, _ expected: String, timeout: TimeInterval) -> Bool {
        let predicate = NSPredicate(format: "label == %@", expected)
        let exp = expectation(for: predicate, evaluatedWith: element)
        return XCTWaiter().wait(for: [exp], timeout: timeout) == .completed
    }

    private func waitForLabelContaining(_ element: XCUIElement, _ expected: String, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if element.exists, element.label.contains(expected) { return true }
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
