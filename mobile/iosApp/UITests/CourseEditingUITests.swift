import XCTest

/// 课程增删改的端到端验收：新增 → 改名 → 删除，外加「点课表空格新建」。
/// 数据会真的写进 App 的 timetable.json，所以最后一步必须删干净。
final class CourseEditingUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
        // 全量 UI 测试在干净安装上跑时，第一次启动会弹通知权限框；
        // 这里先启动一次并点「允许」，后面的用例就不会被系统弹框挡住。
        let warmup = XCUIApplication.courseTable()
        warmup.launch()
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.buttons["允许"]
        if allow.waitForExistence(timeout: 4) {
            allow.tap()
        } else if springboard.buttons["Allow"].waitForExistence(timeout: 1) {
            springboard.buttons["Allow"].tap()
        }
        warmup.terminate()
    }

    func testAddEditDeleteCourse() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 顶栏默认隐藏：先下拉拉出面板，再点「课程」
        openCurtain(app)
        tapWhenReady(app, "header-courses", "「课程」图标")
        XCTAssertTrue(app.buttons["addCourse"].waitForExistence(timeout: 10), "课程页没有「新增」按钮")
        attach(app, "01-课程列表")

        // ---- 新增 ----
        app.buttons["addCourse"].tap()
        let nameField = app.textFields["courseName"]
        XCTAssertTrue(nameField.waitForExistence(timeout: 10), "新增弹窗没打开")
        XCTAssertTrue(app.staticTexts["新增课程"].exists, "标题应该是「新增课程」")
        XCTAssertFalse(app.buttons["deleteCourse"].exists, "新增时不该有删除按钮")
        nameField.tap()
        nameField.typeText("测试课")
        app.buttons["weekday-3"].tap()
        app.textFields["weeksText"].tap()
        app.textFields["weeksText"].typeText("1-4周")
        attach(app, "02-新增课程")
        app.buttons["saveCourse"].tap()

        XCTAssertTrue(
            app.staticTexts["测试课"].waitForExistence(timeout: 10),
            "保存后列表里没出现新课程"
        )
        attach(app, "03-新增成功")

        // ---- 编辑：改名（这时课程名输入框还在可视区，先做它）----
        app.staticTexts["测试课"].tap()
        let editField = app.textFields["courseName"]
        XCTAssertTrue(editField.waitForExistence(timeout: 10), "编辑弹窗没打开")
        XCTAssertTrue(app.staticTexts["编辑课程"].exists, "标题应该是「编辑课程」")
        // 清空：全选删掉再输入（比长按弹菜单稳）
        let existing = (editField.value as? String) ?? ""
        editField.tap()
        editField.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: existing.count))
        editField.typeText("改过的课")
        attach(app, "04-编辑课程")
        app.buttons["saveCourse"].tap()

        XCTAssertTrue(
            app.staticTexts["改过的课"].waitForExistence(timeout: 10),
            "改名后列表没更新"
        )
        attach(app, "05-改名成功")

        // ---- 删除：删除按钮在表单最下面，先滚上来 ----
        app.staticTexts["改过的课"].tap()
        XCTAssertTrue(app.textFields["courseName"].waitForExistence(timeout: 10), "编辑弹窗没打开")
        app.swipeUp()
        let deleteButton = app.buttons["deleteCourse"]
        XCTAssertTrue(deleteButton.waitForExistence(timeout: 5), "编辑时应该有删除按钮")
        attach(app, "06-编辑弹窗底部")
        deleteButton.tap()

        XCTAssertFalse(
            app.staticTexts["改过的课"].waitForExistence(timeout: 3),
            "删除之后列表里不该还有它"
        )
        attach(app, "07-删除成功")
    }

    /// 点课表空格 → 应该按那一格的位置新建（标题「新增课程」）
    func testTapEmptyCellOpensNewCourse() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 周五那一列偏上的位置，正常是空的
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.78, dy: 0.28)).tap()

        XCTAssertTrue(
            app.staticTexts["新增课程"].waitForExistence(timeout: 10),
            "点空格没打开新增弹窗"
        )
        // 新课程还没有名字/教师/教室：摘要仍要可读，不能是空白页。
        XCTAssertTrue(app.staticTexts["未命名课程"].waitForExistence(timeout: 5), "空课程没有显示兜底标题")
        XCTAssertTrue(
            app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "未填写")).firstMatch.exists,
            "缺失字段没有显示「未填写」"
        )
        attach(app, "08-点空格新建")
        app.buttons["取消"].firstMatch.tap()
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
