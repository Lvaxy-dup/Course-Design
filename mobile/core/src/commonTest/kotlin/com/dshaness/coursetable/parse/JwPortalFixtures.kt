package com.dshaness.coursetable.parse

/**
 * 脱敏过的解析样本。
 *
 * 这些 HTML 是**按 JwPortalParser 期望的结构手写的**，值全部换成占位符
 * （张三 / 2023000000 / 示例学院），**不含任何真实个人信息**。
 *
 * ⚠️ 它们是「按 JW-PORTAL-MAP 记的标签名 + 正方 Bootstrap 的常见结构」写的，不是从真实页面
 * 另存下来的：本轮接手时正方会话已失效（见 HANDOFF）。真实页面拿到后要回来复核结构。
 */
internal object JwPortalFixtures {

    val profileHtml: String = """
        <!DOCTYPE html>
        <html>
        <head>
          <title>学生个人信息</title>
          <style>.hide { display: none; }</style>
          <script>var ok = 1 < 2 ? 'a' : 'b';</script>
        </head>
        <body>
          <ul class="nav nav-tabs">
            <li><a href="#tab_1">基本信息</a></li>
            <li><a href="#tab_2">学籍信息</a></li>
            <li><a href="#tab_3">联系方式</a></li>
          </ul>
          <div class="tab-content">
            <div class="tab-pane" id="tab_1">
              <div class="form-group"><label class="control-label">学号</label><div class="col-sm-10">2023000000</div></div>
              <div class="form-group"><label class="control-label">姓名</label><div class="col-sm-10">张三</div></div>
              <div class="form-group"><label class="control-label">姓名拼音</label><div class="col-sm-10">ZHANG SAN</div></div>
              <div class="form-group"><label class="control-label">性别</label><div class="col-sm-10">男</div></div>
              <div class="form-group"><label class="control-label">出生日期</label><div class="col-sm-10">2005-01-01</div></div>
              <div class="form-group"><label class="control-label">民族</label><div class="col-sm-10">汉族</div></div>
            </div>
            <div class="tab-pane" id="tab_2">
              <table class="table">
                <tr><th>学院名称</th><td>示例学院</td><th>系名称</th><td>示例系</td></tr>
                <tr><th>专业名称</th><td>示例专业</td><th>班级名称</th><td>示例2301班</td></tr>
                <tr><th>学制</th><td>四年</td><th>学籍状态</th><td>在籍</td></tr>
              </table>
            </div>
            <div class="tab-pane" id="tab_3">
              <div class="form-group"><label>手机号码</label><div>13800000000</div></div>
              <div class="form-group"><label>电子邮箱</label><div>zhangsan@example.com</div></div>
            </div>
          </div>
          <img id="zp" src="/jwglxt/photo/photo_cxEncodedXszp.html?type=2&amp;encodeXhid=AbC123xyz&amp;zplx=rxhzp" />
        </body>
        </html>
    """.trimIndent()

    /** 个人信息页：没有 tab 锚点的退化布局（全靠「最近的只有一个标题的祖先」分组）。 */
    val profileFlatHtml: String = """
        <html><body>
          <div>
            <h3>基本信息</h3>
            <table>
              <tr><td>学号</td><td>2023000000</td></tr>
              <tr><td>姓名</td><td>张三</td></tr>
            </table>
          </div>
        </body></html>
    """.trimIndent()

    val gradeHtml: String = """
        <html><body>
          <div id="tabGrid">
            <table class="table table-bordered">
              <tr><th>学年</th><th>学期</th><th>课程名称</th><th>成绩</th><th>学分</th><th>绩点</th><th>课程性质</th></tr>
              <tr><td>2025-2026</td><td>1</td><td>高等数学</td><td>92</td><td>5.0</td><td>4.2</td><td>必修</td></tr>
              <tr><td>2025-2026</td><td>1</td><td>大学英语</td><td>85</td><td>3.0</td><td>3.5</td><td>必修</td></tr>
            </table>
          </div>
        </body></html>
    """.trimIndent()

    val examHtml: String = """
        <html><body>
          <table>
            <caption>考试安排</caption>
            <tr><th>课程名称</th><th>考试日期</th><th>考试时间</th><th>考试地点</th><th>座位号</th></tr>
            <tr><td>高等数学</td><td>2026-01-05</td><td>09:00-11:00</td><td>教三-201</td><td>18</td></tr>
          </table>
        </body></html>
    """.trimIndent()

    /** 首页顶栏：菜单项就是这样的 onclick（JW-PORTAL-MAP 第 1 节）。 */
    val menuHtml: String = """
        <html><body>
          <script>function clickMenu(id, path, name, param) { }</script>
          <ul class="nav">
            <li><a href="#" onclick="clickMenu('N2151','/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151','个人课表查询','null')">个人课表查询</a></li>
            <li><a href="#" onclick="clickMenu('N305005','/jwglxt/cjcx/cjcx_cxDgXscj.html','学生成绩查询','null')">学生成绩查询</a></li>
            <li><a href="#" onclick="clickMenu('N1001','/jwglxt/xjyd/xjydsq_cxXjydsq.html?doType=details','学籍异动申请','null')">学籍异动申请</a></li>
          </ul>
        </body></html>
    """.trimIndent()
}
