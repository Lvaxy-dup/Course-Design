import XCTest

/// 「记住账号密码 → 自动登录 → 自动识别课表 → 自动导入」的端到端验收。
///
/// **全程对着本机跑起来的假教务系统**（tools/fake_jw_server.py，由 run-uitest.sh 自动起），
/// 绝不碰真实站点，更不会拿任何账号去试探真实登录接口（正方有锁定）。
/// 测试账号是假的 ASCII 值：testuser / fakepass123。
///
/// 覆盖：
/// 1. 首次：填账号密码、勾「记住」、自动填入并触发**页面自己的**登录 → 课表预览 → 选「覆盖导入」；
/// 2. 重启 App：Keychain 里的账号密码还在 → 打开导入页就自动登录 + 自动读取 + 按上次方式自动导入；
/// 3. 「清除已保存的账号」之后重启 → 不再自动登录。
final class JwAutoLoginUITests: XCTestCase {

    private let fakeBase = "http://127.0.0.1:8765"
    private let fakeUser = "testuser"
    private let fakePassword = "fakepass123"

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 首次手动建立账号 → 预览里选「覆盖导入」；再重启验证自动登录 + 自动导入。
    func testFirstTimeThenAutoLoginOnRelaunch() throws {
        var app = launchApp()
        openJwImport(app)

        XCTAssertEqual(
            app.textFields["jwUrlField"].value as? String,
            fakeBase,
            "地址没有走本地假教务系统"
        )

        typeCredentials(app)
        XCTAssertEqual(app.textFields["jwUserField"].value as? String, fakeUser, "账号没输进去")
        setRemember(app, on: true)
        attach(app, "01-填好账号密码并勾上记住")

        // 协议登录 → 自动读课表（不再打开登录网页）
        app.buttons["jwRead"].tap()

        // 第一次没有「上次的落地方式」，所以应该给预览
        let replace = app.buttons["importReplace"]
        XCTAssertTrue(
            replace.waitForExistence(timeout: 90),
            "没等到课表预览，导入页状态：\(app.staticTexts["jwStatus"].label)"
        )
        attach(app, "02-自动登录后拿到课表预览")

        replace.tap()
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts["toast"], "已覆盖导入", timeout: 10),
            "覆盖导入没有提示"
        )
        attach(app, "03-首次覆盖导入完成")

        // 重启：Keychain 里的账号密码应该还在，打开导入页自动跑完整条链路
        app.terminate()
        app = launchApp()
        // 自动登录可能很快就读完课表并把导入页关掉，所以这里不要求地址栏还在。
        openJwImport(app, expectField: false)
        XCTAssertTrue(
            waitForLabelContaining(app.staticTexts["toast"], "自动导入", timeout: 120),
            "重启后没有自动登录 + 自动导入，导入页状态：\(app.staticTexts["jwStatus"].label)"
        )
        attach(app, "04-重启后自动登录并自动导入")
    }

    /// 「清除已保存的账号」之后，重启不再自动登录。
    func testClearSavedStopsAutoLogin() throws {
        var app = launchApp()
        openJwImport(app)

        // 勾选「记住」本身就会把当前账号密码存进 Keychain（不需要跑一次登录）
        if (app.textFields["jwUserField"].value as? String) != fakeUser {
            typeCredentials(app)
            setRemember(app, on: true)
        }

        app.buttons["jwClearSaved"].tap()
        XCTAssertTrue(
            waitForLabel(app.staticTexts["jwStatus"], "已清除保存的账号密码", timeout: 10),
            "点清除后状态没变：\(app.staticTexts["jwStatus"].label)"
        )
        XCTAssertEqual(
            app.textFields["jwUserField"].value as? String,
            "账号 / 学号",
            "清除后账号框应该空了"
        )
        attach(app, "05-清除已保存的账号")

        // 重启：不该再自动登录
        app.terminate()
        app = launchApp()
        openJwImport(app)
        XCTAssertFalse(
            app.buttons["importReplace"].waitForExistence(timeout: 15),
            "清除之后重启还自动导入了"
        )
        let status = app.staticTexts["jwStatus"]
        XCTAssertTrue(
            status.label.contains("填入学号") || status.label.contains("先填"),
            "清除后应该等用户手动登录，实际状态：\(status.label)"
        )
        attach(app, "06-清除后重启不再自动登录")
    }

    // MARK: - helpers

    private func launchApp() -> XCUIApplication {
        let app = XCUIApplication.courseTable()
        // 把默认教务系统地址指向本地假站：UI 测试绝不碰真实站点
        app.launchEnvironment["COURSETABLE_JW_BASE_URL"] = fakeBase
        app.launch()
        return app
    }

    private func openJwImport(_ app: XCUIApplication, expectField: Bool = true) {
        openCurtain(app, timeout: 15)
        let header = app.buttons["header-importPdf"]
        XCTAssertTrue(header.waitForExistence(timeout: 15), "找不到顶栏「导入」")
        var waits = 0
        while !header.isHittable && waits < 20 {
            usleep(300_000)
            waits += 1
        }
        XCTAssertTrue(header.isHittable, "顶栏「导入」点不到（可能被别的页面盖住）")
        header.tap()

        let entry = app.buttons["importFromJw"]
        XCTAssertTrue(entry.waitForExistence(timeout: 15), "导入页没有「教务系统导入」入口")
        entry.tap()
        if expectField {
            XCTAssertTrue(
                app.textFields["jwUrlField"].waitForExistence(timeout: 15),
                "教务系统导入页没打开"
            )
        }
    }

    private func typeCredentials(_ app: XCUIApplication) {
        let user = app.textFields["jwUserField"]
        XCTAssertTrue(user.waitForExistence(timeout: 10))
        user.tap()
        user.typeText(fakeUser)

        let pass = app.secureTextFields["jwPasswordField"]
        XCTAssertTrue(pass.waitForExistence(timeout: 10), "找不到密码输入框")
        pass.tap()
        pass.typeText(fakePassword)
    }

    private func setRemember(_ app: XCUIApplication, on: Bool) {
        let toggle = app.switches["jwRemember"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10), "没有「记住账号密码，自动登录」勾选框")
        let isOn = (toggle.value as? String) == "1"
        if isOn != on {
            // 点开关本体：元素中心落在标签文字上，独立 Toggle 的标签不一定能切换
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        }
    }

    private func waitForLabel(_ element: XCUIElement, _ expected: String, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if element.exists, element.label == expected { return true }
            usleep(300_000)
        }
        return false
    }

    private func waitForLabelContaining(_ element: XCUIElement, _ text: String, timeout: TimeInterval) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if element.exists, element.label.contains(text) { return true }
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
