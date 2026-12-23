import XCTest

/// 两件事一起验：
/// 1. 新导航（底部标签栏 + 顶栏图标行）——导入页收在顶栏的「导入」图标里；
/// 2. PDF 导入的端到端流程——真的选文件、真的导入、再去课表核对。
///
/// **前置**：样本 PDF 必须在 App 的 Documents 里。`./run-uitest.sh` 会自动办好；
/// 手动跑的话见那个脚本，或把 sample_multipage.pdf 用「文件」App 拖进 徐小助 文件夹。
///
/// 用**宽表样本**：单页样本的内容和 App 预置的示例数据一模一样，导入前后看不出区别。
final class PdfImportUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testNavigationAndPdfImportEndToEnd() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // ---- 1) 新导航：底部四个标签；顶栏默认完全隐藏 ----
        for id in ["tab-timetable", "tab-assistant", "tab-grades", "tab-profile"] {
            XCTAssertTrue(app.buttons[id].waitForExistence(timeout: 10), "底部标签栏缺少 \(id)")
        }
        XCTAssertFalse(app.buttons["header-importPdf"].exists, "默认不该有常驻顶栏图标")
        XCTAssertFalse(app.buttons["header-courses"].exists, "默认不该有常驻顶栏图标")
        attach(app, "01-底部标签栏与无顶栏")

        // ---- 2) 下拉拉出面板，点「导入」切页 ----
        openCurtain(app)
        XCTAssertTrue(app.buttons["header-importPdf"].isHittable, "下拉后没有「导入」图标")
        // 2026-10-16：设置已挪进「我的」页（名片右上角齿轮），不再占顶栏
        XCTAssertFalse(app.buttons["header-settings"].exists, "设置不该再占顶栏位置")
        app.buttons["header-importPdf"].tap()
        XCTAssertTrue(
            app.buttons["importFromPdf"].firstMatch.waitForExistence(timeout: 10),
            "没有切到导入页"
        )
        attach(app, "02-导入页")

        // ---- 3) 选 PDF ----
        app.buttons["importFromPdf"].firstMatch.tap()
        let sample = locateSample(in: app)
        XCTAssertTrue(
            sample.waitForExistence(timeout: 10),
            "没找到样本 PDF —— 先把 sample_multipage.pdf 拷进 App 容器的 Documents"
        )
        sample.tap()

        XCTAssertTrue(
            app.staticTexts["识别到 5 节课"].waitForExistence(timeout: 30),
            "没解析出 5 节课"
        )
        attach(app, "03-识别预览")

        // ---- 4) 覆盖导入：自动切回课表 + 弹提示 ----
        // 悬浮胶囊覆盖在页面底部：先把「覆盖导入」滚到胶囊上方，否则点下去会点到「我的」标签。
        let replace = app.buttons["importReplace"].firstMatch
        let safeBottom = app.frame.maxY - 120
        var scrolls = 0
        while scrolls < 6, replace.exists, replace.frame.maxY > safeBottom {
            app.swipeUp()
            scrolls += 1
        }
        replace.tap()
        XCTAssertTrue(
            app.staticTexts["已覆盖导入 5 节课"].waitForExistence(timeout: 10),
            "导入后没有提示"
        )
        attach(app, "04-导入完成")

        // 导入后应当自动切回课表（课表页的内容出现即可）
        XCTAssertTrue(
            app.staticTexts["JavaEE基础"].waitForExistence(timeout: 10),
            "课表里没出现导入的课"
        )
        XCTAssertFalse(app.staticTexts["高等数学"].exists, "覆盖导入之后不该还有预置的课")
        attach(app, "05-课表已更新")
    }

    /// 选择器会记住上次停在哪儿：可能直接在 App 的文件夹里，也可能停在「最近项目」或侧栏。
    ///
    /// 兜底路径「浏览 → 我的iPhone → 徐小助」不能用固定类型去找元素——
    /// 同一个东西在不同状态下有时是 Cell、有时是 Button（实测踩过），
    /// 所以统一按「任意类型 + 标识或文案」命中。
    private func locateSample(in app: XCUIApplication) -> XCUIElement {
        let sample = app.cells["宽表样本, pdf"].firstMatch
        if sample.waitForExistence(timeout: 5) { return sample }

        tapAny(app, ["浏览"])
        tapAny(app, ["DOC.sidebar.item.我的iPhone", "我的iPhone"])
        // 「文件」App 里这个文件夹用的是 App 的**显示名**；2026-10-16 改名「徐小助」后
        // 就不再是 CourseTable 了（旧名留作兜底）。
        tapAny(app, ["DOC.sidebar.item.徐小助", "徐小助", "DOC.sidebar.item.CourseTable", "CourseTable"])

        return sample
    }

    private func tapAny(_ app: XCUIApplication, _ keys: [String]) {
        for key in keys {
            let predicate = NSPredicate(format: "identifier == %@ OR label == %@", key, key)
            let element = app.descendants(matching: .any).matching(predicate).firstMatch
            if element.waitForExistence(timeout: 3), element.isHittable {
                element.tap()
                return
            }
        }
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
