import XCTest

/// 粘贴文本导入 + 背景图（含模糊）。
///
/// 背景图那条依赖模拟器相册里有图：`xcrun simctl addmedia booted /tmp/ct-bg-test.png`。
final class ImportAndBackgroundUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testPasteTextImport() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 顶栏默认隐藏：先下拉拉出面板，再点「导入」
        openCurtain(app)
        tapWhenReady(app, "header-importPdf", "「导入」图标")
        XCTAssertTrue(app.buttons["importFromText"].waitForExistence(timeout: 10), "导入页没有「粘贴文本」")
        attach(app, "01-导入页两个入口")

        app.buttons["importFromText"].tap()
        let editor = app.textViews["pasteTextEditor"]
        XCTAssertTrue(editor.waitForExistence(timeout: 10), "粘贴弹窗没打开")
        editor.tap()
        editor.typeText("星期一\n高等数学\n(1-2节)1-16周/场地:教三-201/教师:张伟\n")
        attach(app, "02-粘贴文本弹窗")
        app.buttons["parsePastedText"].tap()

        XCTAssertTrue(
            app.staticTexts["识别到 1 节课"].waitForExistence(timeout: 10),
            "粘贴的文本没解析出课程"
        )
        attach(app, "03-粘贴文本预览")
        XCTAssertTrue(app.staticTexts["高等数学"].exists, "预览里没有课程名")
        app.buttons["取消"].firstMatch.tap()
    }

    func testSetBackgroundImage() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        openSettings(app)
        XCTAssertTrue(app.staticTexts["设置"].waitForExistence(timeout: 10), "没进设置页")
        openPersonalization(app)

        // 「背景图片」在「个性化」二级页里，先滚到**可点**为止。
        // 判据用 isHittable：元素在无障碍树里不代表在可视区。
        let pick = app.buttons["pickBackground"]
        scrollUntilHittable(app, pick, "「背景图片」")
        attach(app, "04-外观分组")
        // ⚠️ 必须按坐标点。直接 pick.tap() 时 XCUITest 会先做一次「滚动到可见」，
        // 而那一下横向/纵向拖拽会被下拉菜单的手势吃掉 —— 结果菜单被拉开、选择器没打开
        // （实测踩过，排查了四轮）。
        pick.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()

        // 相册选择器（系统进程）：等它真的出现——判据用它自己的标识，
        // 不能用 app.images.count（App 自己的箭头图标也会被算进去）
        let photo = app.images.matching(identifier: "PXGGridLayout-Info").firstMatch
        if !photo.waitForExistence(timeout: 20) {
            print("PROBE-PICKER-FAILED-START")
            print(app.debugDescription)
            print("PROBE-PICKER-FAILED-END")
        }
        XCTAssertTrue(
            photo.waitForExistence(timeout: 5),
            "相册选择器没出现（或相册里没照片，先 xcrun simctl addmedia）"
        )
        attach(app, "05-相册选择器")
        photo.tap()

        // 选完之后设置页那一行应当变成「已设置」，并出现模糊滑杆
        XCTAssertTrue(
            app.staticTexts["已设置，铺在课表下面"].waitForExistence(timeout: 15),
            "选完图之后没提示已设置"
        )
        XCTAssertTrue(app.sliders["blurSlider"].exists, "没出现模糊滑杆")
        attach(app, "06-背景图已设置")

        // 把模糊拉到中间，再去课表看效果
        app.sliders["blurSlider"].adjust(toNormalizedSliderPosition: 0.4)
        attach(app, "07-模糊已调整")
        tapWhenReady(app, "tab-timetable", "「课表」标签")
        attach(app, "08-课表带背景图")

        // 收尾：清掉背景，别把状态留给用户。
        // 新导航会保留「我的」的路由：切回去通常还在个性化页，直接清；
        // 只有路由被重置时才重新走「设置 → 个性化」。
        tapWhenReady(app, "tab-profile", "「我的」标签")
        if !app.buttons["clearBackground"].exists {
            openSettings(app)
            openPersonalization(app)
        }
        let clear = app.buttons["clearBackground"]
        scrollUntilHittable(app, clear, "「清除」")
        if clear.isHittable {
            clear.tap()
            XCTAssertTrue(
                app.staticTexts["选一张图片铺在课表下面"].waitForExistence(timeout: 10),
                "清除之后没回到未设置状态"
            )
        }
    }

    /// 往上滚到大元素可点为止（比等 exists 靠谱）。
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
