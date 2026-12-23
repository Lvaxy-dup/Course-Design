import XCTest
import CoreImage

/// 「我的组织」的端到端验收（iOS）：入口 → 列表 → 创建 → 详情 / 可用性表 →
/// 我的二维码（用 CoreImage 独立扫回）→ 相机权限被拒的分支。
///
/// 全程离线：不联网、不碰真实教务站点。相机在模拟器上没有硬件，
/// `run-uitest.sh` 会先 `simctl privacy deny camera`，保证「被拒」分支走的是真分支。
final class OrgUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    /// 入口 → 创建组织 → 详情里出现成员与一周可用性表。
    func testOrgCreateAndAvailabilityTable() throws {
        let app = launchApp()
        openProfile(app)
        openOrgList(app)
        attach(app, "org-01-列表空态")

        let createdName = createOrg(app, name: "OrgUITestA")
        XCTAssertTrue(app.buttons["org-qr"].waitForExistence(timeout: 10), "组织详情没打开")
        XCTAssertTrue(app.staticTexts["一周可用性"].waitForExistence(timeout: 10), "详情里没有可用性表")
        XCTAssertTrue(app.staticTexts["周一"].exists, "可用性表没有周一行")
        XCTAssertTrue(app.staticTexts["上午"].exists, "可用性表没有上午列")
        XCTAssertTrue(app.staticTexts["下午"].exists, "可用性表没有下午列")
        attach(app, "org-02-详情-可用性表")

        // 返回列表，组织还在
        app.buttons["profile-back"].tap()
        XCTAssertTrue(app.buttons["org-create"].waitForExistence(timeout: 5), "没回到组织列表")
        XCTAssertTrue(app.staticTexts[createdName].exists, "列表里没有刚创建的组织")
        attach(app, "org-03-列表")
    }

    /// 我的二维码：先填姓名/班级，再把整屏截图用 CoreImage 独立扫回——
    /// 验的是「画出来的这张图真的能被二维码识别器读出来」，不是只看字符串。
    func testOrgQrCodeIsScannable() throws {
        let app = launchApp()
        openProfile(app)
        openOrgList(app)
        _ = createOrg(app, name: "OrgUITestB")

        app.buttons["org-qr"].tap()
        XCTAssertTrue(app.textFields["org-self-name"].waitForExistence(timeout: 10), "二维码页没打开")

        let nameField = app.textFields["org-self-name"]
        nameField.tap()
        nameField.typeText("Li Si")
        nameField.typeText("\n")

        let classField = app.textFields["org-self-class"]
        classField.tap()
        classField.typeText("Class 2302")
        classField.typeText("\n")

        let size = app.staticTexts["org-qr-size"]
        XCTAssertTrue(size.waitForExistence(timeout: 10), "二维码没有生成")
        XCTAssertTrue(
            size.label.contains("1800") || size.label.contains("1,800"),
            "容量提示不对：\(size.label)"
        )
        attach(app, "org-04-二维码")

        let screenshot = app.screenshot()
        let codes = decodeQrCodes(in: screenshot.image)
        XCTAssertTrue(
            codes.contains { $0.hasPrefix("XZ1.") },
            "二维码没能被 CoreImage 独立扫回；解到：\(codes)"
        )
    }

    /// 相机权限被拒绝：扫码页给可读提示 + 「去设置」+「从相册选择」，不白屏、不崩。
    func testScanPageShowsCameraDeniedHint() throws {
        // 模拟器没有相机硬件，simctl privacy 也不支持 camera；用 DEBUG-only 的启动环境
        // 把权限初始状态钉成「被拒」，验的是 App 自己的 denied 分支。
        let app = launchApp(denyCamera: true)
        openProfile(app)
        openOrgList(app)
        _ = createOrg(app, name: "OrgUITestC")

        app.buttons["org-scan"].tap()
        XCTAssertTrue(
            app.staticTexts["org-scan-denied"].waitForExistence(timeout: 15),
            "相机被拒时没有可读提示"
        )
        XCTAssertTrue(app.buttons["org-scan-settings"].exists, "没有「去设置」")
        XCTAssertTrue(app.buttons["org-scan-gallery"].exists, "没有「从相册选择」")
        attach(app, "org-05-相机权限被拒")
    }

    // MARK: - helpers

    private func launchApp(denyCamera: Bool = false) -> XCUIApplication {
        let app = XCUIApplication.courseTable()
        // 和别的 Profile 测试一样指向假站，绝不碰真实教务系统
        app.launchEnvironment["COURSETABLE_JW_BASE_URL"] = "http://127.0.0.1:8765"
        if denyCamera {
            app.launchEnvironment["COURSETABLE_UI_TEST_DENY_CAMERA"] = "1"
        }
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

    private func openOrgList(_ app: XCUIApplication) {
        tapWhenReady(app, "profile-org", "「我的组织」入口", timeout: 15)
        XCTAssertTrue(app.buttons["org-create"].waitForExistence(timeout: 10), "组织列表没打开")
    }

    /// 创建一个组织并返回实际名字。名字带时间戳，保证同一个模拟器上重复跑也不会撞名。
    @discardableResult
    private func createOrg(_ app: XCUIApplication, name prefix: String) -> String {
        let suffix = String(Int(Date().timeIntervalSince1970) % 100_000)
        let name = prefix + "-" + suffix
        app.buttons["org-create"].tap()
        let field = app.textFields["org-name-field"]
        XCTAssertTrue(field.waitForExistence(timeout: 10), "创建组织输入框没出来")
        field.tap()
        field.typeText(name)
        app.buttons["org-create-confirm"].tap()
        XCTAssertTrue(app.buttons["org-qr"].waitForExistence(timeout: 10), "创建后没进组织详情")
        return name
    }

    private func decodeQrCodes(in image: UIImage) -> [String] {
        guard let ciImage = CIImage(image: image) else { return [] }
        let detector = CIDetector(
            ofType: CIDetectorTypeQRCode,
            context: nil,
            options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]
        )
        let features = detector?.features(in: ciImage) as? [CIQRCodeFeature] ?? []
        return features.compactMap { $0.messageString }
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
