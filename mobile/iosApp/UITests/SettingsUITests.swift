import XCTest

/// 设置页的端到端验收：菜单进得去、四个分组都在、深浅色真的生效、
/// 「快速生成作息时间」和「单节时间」两个弹窗打得开。
final class SettingsUITests: XCTestCase {

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testSettingsScreen() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        // 2026-10-16：设置入口从顶栏挪到了「我的」页名片右上角的齿轮
        openSettings(app)
        attach(app, "01-设置页")

        // 学期分组的一些关键项
        for label in ["学期名称", "开学第一周周一", "总周数", "显示周末", "显示晚课"] {
            XCTAssertTrue(app.staticTexts[label].exists, "设置页缺少「\(label)」")
        }
        XCTAssertTrue(app.staticTexts["外观与个性化"].exists, "设置页缺少个性化入口")

        // 快速生成作息时间
        app.buttons["openGenerator"].firstMatch.tap()
        XCTAssertTrue(
            app.staticTexts["快速生成作息时间"].waitForExistence(timeout: 10),
            "生成器没打开"
        )
        attach(app, "02-快速生成作息时间")
        app.buttons["取消"].firstMatch.tap()

        // 单节时间
        app.buttons["period-1"].firstMatch.tap()
        XCTAssertTrue(app.buttons["savePeriodTime"].waitForExistence(timeout: 10), "单节时间弹窗没开")
        attach(app, "03-单节时间")
        app.buttons["取消"].firstMatch.tap()

        // 个性化内容（问候语 / 格子 / 饱和度 / 深浅色）都收进了二级页
        openPersonalization(app)
        attach(app, "02-个性化")
        XCTAssertTrue(app.staticTexts["顶栏问候语"].exists, "二级页缺少问候语")
        XCTAssertTrue(app.staticTexts["每格高度"].exists)
        XCTAssertTrue(app.staticTexts["每格宽度"].exists)
        XCTAssertTrue(app.staticTexts["颜色饱和度"].exists, "二级页缺少课程色饱和度")

        // 深浅色：切深色应当立刻生效
        app.buttons["深色"].firstMatch.tap()
        attach(app, "04-深色")
        XCTAssertTrue(app.buttons["深色"].firstMatch.isSelected, "深色没有选中")

        // 切回来，别把状态留给用户
        app.buttons["跟随系统"].firstMatch.tap()
        attach(app, "05-回到跟随系统")
    }

    /// 「设置」是「我的」的二级页：从名片齿轮进去，底部标签栏仍高亮「我的」，
    /// 返回箭头要回到「我的」一级（不是顶层 Tab 的切换，也不是退出）。
    func testSettingsIsSecondLevelOfProfile() throws {
        let app = XCUIApplication.courseTable()
        app.launch()

        openSettings(app)
        attach(app, "06-设置是「我的」的二级页")
        // 设置页里底部标签栏仍高亮「我的」（它本来就是「我的」的子页）
        XCTAssertTrue(app.buttons["tab-profile"].isSelected, "设置页底部标签没有高亮「我的」")

        // 返回箭头落到「我的」一级：三个一级入口在，设置页的标志项不该还在
        let back = app.buttons["profile-back"]
        XCTAssertTrue(back.waitForExistence(timeout: 5), "设置页没有返回箭头")
        back.tap()
        XCTAssertTrue(
            app.buttons["profile-section-personal"].waitForExistence(timeout: 10),
            "从设置返回没有落到「我的」"
        )
        XCTAssertFalse(app.staticTexts["学期名称"].exists, "返回之后还停在设置页")
        attach(app, "07-返回落到我的")
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = name
        shot.lifetime = .keepAlways
        add(shot)
    }
}
