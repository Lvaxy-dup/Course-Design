#!/usr/bin/env python3
"""本地假的正方 v9 教务系统，验证原生 RSA 协议和原有页面脚本导入。

**绝不连真实教务系统**，也绝不拿真账号去试探（正方输错多次会锁账号）。
它模仿真实登录页的关键结构，用来证明：

1. 自动填充脚本调用的是**页面自己的**登录处理（页面在 #dl 的 click 里做了一次
   客户端变换，并把 clientEncrypted=1 一起提交；没走页面处理的话服务端会拒）；
2. 登录成功后 URL 变化（302 到 index_initMenu.html），App 据此判定成功；
3. 课表查询页有 #xnm/#xqm，抓取脚本能调接口拿到 kbList JSON。

用法：
    python3 tools/fake_jw_server.py [--port 8765]
    安卓模拟器用 http://10.0.2.2:<port>，iOS 模拟器用 http://127.0.0.1:<port>

使用 --rsa-key 指向 tools/FakeJwKey.java 生成的临时 JSON 密钥时，校验原生 RSA 密文；
不提供则兼容 iOS 页面脚本的假变换。/__stats 查看登录次数，/__expire 使会话失效。
加 --academic-demo 时 GET /__publish 模拟学校「新发布」：当前学期多出两门成绩、
大学英语排好时间、新增线性代数考试、高等数学换考场（验证清晨检查与「新」标记）；/__unpublish 撤回。
加 --require-csrf 时成绩/考试查询必须带页面里的 CSRF 令牌，缺失就回 200 +「错误提示」页
（复现 2026-10-18 真机上的 2204 字节错误页）。
测试账号是**假值**（ASCII，方便 UI 自动化输入）：
    --user testuser --password fakepass123
"""

import argparse
import base64
import json
import hashlib
import html
import pathlib
import sys
import time
import urllib.parse
import uuid
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ARGS = None
SAMPLE = ""
RSA_KEY = None
SELECTION_PICKED = []
SELECTION_CLOSED = False

# 选课演示数据：全部编造（示例老师 / 示例楼），只用于本机界面验证。
# 课程列表按「一个教学班一行」返回，和正方常见做法一致：同一门课有几个班就出现几次。
SELECTION_CATEGORIES = [('10', 'DEMO_ROUND', '通识选修'), ('05', 'DEMO_ROUND_PE', '体育')]
SELECTION_COURSES = {
    '10': [
        ('GE1021', '摄影艺术与生活', '2', [
            ('A', '王老师', '星期三第9-10节{1-8周}', '博学楼 201', 28, 30),
            ('B', '李老师', '星期四第11-12节{1-16周}', '博学楼 305', 12, 60)]),
        ('GE1033', '音乐鉴赏', '1', [
            ('A', '周老师', '星期二第11-12节{1-8周}', '艺术楼 104', 60, 60)]),
        ('GE2010', '创新创业基础', '2', [
            ('A', '赵老师', '星期三第3-4节{1-16周}', '致远楼 410', 41, 80),
            ('B', '钱老师', '星期五第5-6节{1-16周}', '致远楼 412', 79, 80)]),
        ('GE2104', '中国传统文化概论', '2', [
            ('A', '孙老师', '星期一第11-12节{2-16周(双)}', '明德楼 108', 33, 100)]),
        ('GE3002', '大学生心理健康', '1', [
            ('A', '吴老师', '星期六第1-2节{1-8周}', '图书馆报告厅', 150, 200),
            ('B', '郑老师', '星期日第3-4节{1-8周}', '图书馆报告厅', 196, 200),
            ('C', '冯老师', '待定', '', 0, 200)]),
    ],
    '05': [
        ('PE1101', '大学体育（篮球）', '1', [
            ('A', '陈老师', '星期二第3-4节{1-16周}', '东篮球场', 38, 40),
            ('B', '褚老师', '星期四第3-4节{1-16周}', '东篮球场', 40, 40),
            ('C', '卫老师', '星期五第1-2节{1-16周}', '西篮球场', 22, 40)]),
        ('PE1105', '大学体育（羽毛球）', '1', [
            ('A', '蒋老师', '星期一第5-6节{1-16周}', '体育馆二楼', 30, 30),
            ('B', '沈老师', '星期三第5-6节{1-16周}', '体育馆二楼', 18, 30)]),
    ],
}
# 学校已经排好的课（演示「已选」与冲突）：周三 3-4、周四 11-12 有课。
SELECTION_PRESET = [
    {'kch_id': 'MA1001', 'jxb_id': 'MA1001_A', 'kcmc': '高等数学A（上）', 'xf': '5', 'jsxx': '示例老师',
     'sksj': '星期一第1-2节{1-16周};星期三第1-2节{1-16周}', 'jxdd': '博学楼 101'},
    {'kch_id': 'EN1001', 'jxb_id': 'EN1001_C', 'kcmc': '大学英语（一）', 'xf': '3', 'jsxx': '示例老师',
     'sksj': '星期三第3-4节{1-16周}', 'jxdd': '外语楼 305'},
    {'kch_id': 'MA1003', 'jxb_id': 'MA1003_B', 'kcmc': '线性代数', 'xf': '2', 'jsxx': '示例老师',
     'sksj': '星期四第11-12节{1-8周}', 'jxdd': '博学楼 203'},
]


def selection_sections(course_id):
    for rows in SELECTION_COURSES.values():
        for cid, name, credit, sections in rows:
            if cid == course_id:
                return name, credit, sections
    return None


def selection_index():
    links = ''.join('<a onclick="queryCourse(this,\'%s\',\'%s\',\'2024\',\'DEMO_MAJOR\')">%s</a>' % c
                    for c in SELECTION_CATEGORIES)
    return ('<input id="iskxk" value="%s"><input id="csrftoken" value="fake-selection-csrf">'
            '<input id="xkxnm" value="2026"><input id="xkxqm" value="3">'
            '<input id="rwlx" value="2"><input id="xklc" value="2">'
            '<input id="njdm_id" value="2024"><input id="zyh_id" value="DEMO_MAJOR">%s'
            % ('0' if SELECTION_CLOSED else '1', links)).encode('utf-8')


def selection_reply(path, form):
    if path.endswith('zzxkyzb_cxZzxkYzbDisplay.html'):
        return selection_index(), 'text/html; charset=utf-8'
    if path.endswith('zzxkyzb_cxZzxkYzbPartDisplay.html'):
        rows = [{'kch_id': cid, 'kcmc': name, 'xf': credit, 'jxb_id': cid + '_' + key, 'yxzrs': str(taken)}
                for cid, name, credit, sections in SELECTION_COURSES.get(form.get('kklxdm', ''), [])
                for key, _, _, _, taken, _ in sections]
        start = int(form.get('kspage', '1') or 1) - 1
        end = int(form.get('jspage', '50') or 50)
        return json.dumps({'tmpList': rows[start:end]}, ensure_ascii=False).encode(), 'application/json'
    if path.endswith('zzxkyzbjk_cxJxbWithKchZzxkYzb.html'):
        cid = form.get('kch_id', '')
        found = selection_sections(cid)
        if not found:
            return b'"0"', 'application/json'
        picked = {p['jxb_id'] for p in SELECTION_PICKED}
        return json.dumps([{'jxb_id': cid + '_' + key, 'do_jxb_id': cid + '_' + key + '_opaque', 'jsxx': teacher,
                            'sksj': when, 'jxdd': where,
                            'yxzrs': str(taken + (1 if cid + '_' + key in picked else 0)), 'jxbrl': str(cap)}
                           for key, teacher, when, where, taken, cap in found[2]], ensure_ascii=False).encode(), 'application/json'
    if path.endswith('zzxkyzb_cxZzxkYzbChoosedDisplay.html'):
        return json.dumps(SELECTION_PRESET + SELECTION_PICKED, ensure_ascii=False).encode(), 'application/json'
    if path.endswith('zzxkyzbjk_xkBcZyZzxkYzb.html'):
        cid = form.get('kch_id', '')
        found = selection_sections(cid)
        rounds = {c[1] for c in SELECTION_CATEGORIES}
        if SELECTION_CLOSED or form.get('xkkz_id') not in rounds:
            reply = {'flag': '0', 'msg': '选课未开放'}
        elif form.get('csrftoken') != 'fake-selection-csrf':
            reply = {'flag': '0', 'msg': '令牌不匹配'}
        elif not found:
            reply = {'flag': '0', 'msg': '课程不存在'}
        else:
            match = [x for x in found[2] if form.get('jxb_ids') == cid + '_' + x[0] + '_opaque']
            if not match:
                reply = {'flag': '0', 'msg': '教学班凭据错误'}
            elif match[0][4] >= match[0][5]:
                reply = {'flag': '0', 'msg': '该教学班人数已满'}
            else:
                key, teacher, when, where, _, _ = match[0]
                SELECTION_PICKED.append({'kch_id': cid, 'jxb_id': cid + '_' + key, 'kcmc': found[0], 'xf': found[1],
                                         'jsxx': teacher, 'sksj': when, 'jxdd': where})
                reply = {'flag': '1', 'msg': '成功'}
        return json.dumps(reply, ensure_ascii=False).encode(), 'application/json'
    return b'not found', 'text/plain'


# ───────────── --tools-demo：空闲教室 + 教学评价（全部编造，只给本机 UI 验证用）
ROOM_OPTIONS = (pathlib.Path(__file__).resolve().parent.parent / 'core/src/jvmTest/resources/rooms/options.html')
ROOM_BUILDINGS = {
    '3': [('ZL', '主楼', 12), ('BX', '博学楼', 6), ('TS', '图书馆', 5), ('GK', '工科楼', 8)],
    'AEC105B9D228606ED652D6A07C71371F': [('DX', '大学路一教', 5), ('DY', '大学路二教', 4)],
}
ROOM_CATEGORIES = [('003', '公用普教'), ('013', '公用多媒体'), ('015', '录播教室')]


def demo_rooms(campus):
    rooms = []
    for code, name, floors in ROOM_BUILDINGS.get(campus, []):
        for floor in range(1, floors + 1):
            for n in range(1, 7):
                h = int(hashlib.md5(('%s%d%d' % (code, floor, n)).encode()).hexdigest(), 16)
                seats = [30, 35, 48, 60, 70, 90, 120, 160][h % 8]
                cat = ROOM_CATEGORIES[(h >> 4) % 3] if seats < 120 else ROOM_CATEGORIES[1]
                rooms.append({'cd_id': '%s%02d%02d' % (code, floor, n), 'cdbh': '%s%02d%02d' % (code, floor, n),
                              'cdmc': '%s-%d%02d' % (name, floor, n), 'cdlbmc': cat[1], 'cdlb_id': cat[0],
                              'xqmc': '文昌校区' if campus == '3' else '大学路校区', 'jxlmc': name, 'lh': code,
                              'lch': str(floor), 'zws': str(seats), 'kszws1': str(seats // 2), 'xqh_id': campus})
    return rooms


def rooms_reply(path, form):
    if path.endswith('/cdjy/cdjy_cxXqjc.html'):
        campus = form.get('xqh_id', '3')
        return json.dumps({'jcList': [{'JCMC': str(i)} for i in range(1, 13)],
                           'lhList': [{'JXLDM': c, 'JXLMC': n} for c, n, _ in ROOM_BUILDINGS.get(campus, [])]},
                          ensure_ascii=False).encode()
    if path.endswith('/cdjy/cdjy_cxQtlb.html'):
        return json.dumps({'nxqzcList': [{'dxqzc': str(i), 'zczt': '1'} for i in range(1, 20)]}).encode()
    if path.endswith('/query/query_cxEjjxcdlbList.html'):
        return json.dumps([] if form.get('sscdlb_id') != '013' else
                          [{'CDLB_ID': '013A', 'CDLBMC': '智慧教室'}, {'CDLB_ID': '013B', 'CDLBMC': '普通多媒体'}],
                          ensure_ascii=False).encode()
    # 查询：按时段给一个稳定的「空闲」集合，节次越多空的越少
    campus = form.get('xqh_id', '3')
    periods = bin(int(form.get('jcd', '0') or 0)).count('1')
    rate = max(22, 88 - 5 * periods)
    rows = []
    for r in demo_rooms(campus):
        h = int(hashlib.md5((r['cd_id'] + form.get('zcd', '') + form.get('xqj', '') + form.get('jcd', '')).encode()).hexdigest(), 16)
        if h % 100 >= rate:
            continue
        if form.get('lh') and r['lh'] != form['lh']:
            continue
        if form.get('cdlb_id') and r['cdlb_id'] != form['cdlb_id']:
            continue
        if form.get('qszws') and int(r['zws']) < int(form['qszws']):
            continue
        if form.get('jszws') and int(r['zws']) > int(form['jszws']):
            continue
        if form.get('cdmc') and form['cdmc'] not in r['cdmc']:
            continue
        rows.append(r)
    page = int(form.get('queryModel.currentPage', '1') or 1)
    size = int(form.get('queryModel.showCount', '15') or 15)
    return json.dumps({'currentPage': page, 'totalResult': len(rows), 'showCount': size,
                       'totalPage': (len(rows) + size - 1) // size,
                       'items': rows[(page - 1) * size:page * size]}, ensure_ascii=False).encode()


EVAL_COURSES = [
    ('C01', '操作系统', 'T01', '王建国', '1'), ('C02', '软件工程', 'T02', '李晓燕', '1'),
    ('C03', '移动应用开发技术', 'T03', '陈思远', '0'), ('C04', 'JavaEE基础', 'T04', '赵敏', '-1'),
    ('C05', 'Linux原理与应用', 'T05', '刘洋', '-1'), ('C06', '马克思主义基本原理', 'T06', '孙丽', '-1'),
    ('C06', '马克思主义基本原理', 'T07', '周涛', '-1'), ('C08', '大学体育（篮球）', 'T08', '吴静', '-1'),
]
EVAL_STATUS = {t: st for _, _, t, _, st in EVAL_COURSES}
EVAL_SAVED = {'T03': ({(0, 0): 'B', (0, 1): 'A', (0, 2): 'A', (0, 3): 'A', (1, 0): 'A', (1, 1): 'B', (1, 2): 'A', (1, 3): 'A', (1, 4): 'A'}, '实验课安排得很充实')}
EVAL_TABLES = [
    ('P1', '教学态度', ['遵守教学纪律，按时上下课，不随意调停课', '备课充分，讲授熟练，条理清晰',
                     '关心学生，耐心解答课内外疑问', '作业布置适量，批改及时认真']),
    ('P2', '教学内容与方法', ['教学内容充实，重点难点突出', '讲解深入浅出，善于启发引导',
                         '合理运用多媒体等教学手段', '课堂互动良好，能调动学习积极性', '通过本课程学习收获明显']),
]
EVAL_LABELS = [('A', '优秀'), ('B', '良好'), ('C', '中等'), ('D', '及格'), ('E', '不及格')]


def eval_rows():
    return [{'jxb_id': 'JXB' + c, 'kch_id': c, 'jgh_id': t, 'xsdm': '01', 'pjmbmcb_id': 'M1', 'kcmc': name, 'jzgmc': teacher,
             'tjzt': EVAL_STATUS[t], 'tjztmc': {'1': '已评完', '0': '已保存', '-1': '未评'}[EVAL_STATUS[t]]}
            for c, name, t, teacher, _ in EVAL_COURSES]


def eval_page(form):
    t = form.get('jgh_id', '')
    course = next((c for c in EVAL_COURSES if c[2] == t), None)
    if not course:
        return b'not found'
    saved, comment = EVAL_SAVED.get(t, ({}, ''))
    tables = []
    for j, (pid, _, titles) in enumerate(EVAL_TABLES):
        rows = []
        for k, title in enumerate(titles):
            opts = ''.join('<label><input type="radio" name="%s_%d" data-pfdjdmxmb_id="%s%d%d" %s>%s</label>'
                           % (pid, k, code, j, k, 'checked' if saved.get((j, k)) == code else '', label)
                           for code, label in EVAL_LABELS)
            rows.append('<tr class="tr-xspj" data-pjzbxm_id="%s_%d" data-pfdjdmb_id="R1" data-zsmbmcb_id="M1" data-dtlx="2" data-sfbt="1">'
                        '<td>%s</td><td><div class="form-group">%s</div></td></tr>' % (pid, k, title, opts))
        tables.append('<table class="table-xspj" data-pjzbxm_id="%s">%s</table>' % (pid, ''.join(rows)))
    return ('<input id="xspjpykz" value="1"><input id="xspjpybtkz" value="0"><input id="xspjpyzskz" value="200">'
            '<div class="xspj-body" data-jxb_id="JXB%s" data-kch_id="%s" data-jgh_id="%s" data-xsdm="01" data-ztpjbl="100" data-jszdpjbl="0" data-xykzpjbl="0">'
            '<div class="panel-pjdx" data-pjmbmcb_id="M1" data-pjdxdm="01" data-fxzgf="" data-xspfb_id="">%s'
            '<textarea id="M1_py" maxlength="200">%s</textarea></div></div>'
            % (course[0], course[0], t, ''.join(tables), html.escape(comment))).encode('utf-8')


def eval_write(path, form):
    t = form.get('jgh_id', '')
    if t not in EVAL_STATUS or EVAL_STATUS[t] == '1':
        return json.dumps('该课程已提交', ensure_ascii=False).encode()
    answers = {}
    for j, (_, _, titles) in enumerate(EVAL_TABLES):
        for k in range(len(titles)):
            value = form.get('modelList[0].xspjList[%d].childXspjList[%d].pfdjdmxmb_id' % (j, k), '')
            answers[(j, k)] = value[:1]
    EVAL_SAVED[t] = (answers, urllib.parse.unquote(form.get('modelList[0].py', '')))
    submit = path.endswith('xspj_tjXspj.html')
    EVAL_STATUS[t] = '1' if submit else '0'
    return json.dumps('提交成功' if submit else '保存成功', ensure_ascii=False).encode()


# 班级接口来自脱敏抓包的字段合同；初始筛选页为代表性 HTML，真实学校页仍需在线核对。
CLASS_PAGE = '''<html><input name="csrftoken" value="fake-class-csrf">
<select id="xnm"><option value="2026">2026-2027</option><option value="2025">2025-2026</option></select>
<select id="xqm"><option value="3">第1学期</option><option value="12">第2学期</option></select>
<select id="jg_id"><option value="DEPT">示例院系</option><option value="EMPTY">暂无班级院系</option></select>
<select id="njdm_id"><option value="2024">2024</option></select>
<select id="xqh_id"><option value="3">示例校区</option></select></html>'''

LOGIN_PAGE = """<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>教务系统登录</title>
<style>body{font-family:-apple-system,sans-serif;margin:24px}input,button{font-size:16px;padding:6px;margin:4px 0}label{display:block}</style>
</head><body>
<h2>中国矿业大学徐海学院教务系统（本地假站）</h2>
<p id="error" style="color:#c00">{error}</p>
<form id="loginForm" method="post" action="/jwglxt/xtgl/login_slogin.html">
  <input type="hidden" name="csrftoken" id="csrftoken" value="fake-csrf">
  <input type="hidden" name="mmsfjm" id="mmsfjm" value="1">
  <input type="hidden" name="clientEncrypted" id="clientEncrypted" value="">
  <input type="password" name="mm" id="hidMm" style="display:none">
  <label>用户名 <input type="text" name="yhm" id="yhm" placeholder="用户名" autocomplete="off"></label>
  <label>密码 <input type="text" name="mm" id="mm" placeholder="密码" autocomplete="off" onfocus="this.type='password'"></label>
  <button type="button" id="dl">登 录</button>
</form>
<script>
// 模仿正方登录页：登录按钮自己有处理，做一次客户端「加密」再提交。
document.getElementById('dl').addEventListener('click', function () {
  var mm = document.getElementById('mm').value;
  var enc = 'JF:' + mm;                       // 假的「加密」，服务端认这个前缀
  var b64 = btoa(unescape(encodeURIComponent(enc)));
  document.getElementById('mm').value = b64;
  document.getElementById('hidMm').value = b64;
  document.getElementById('clientEncrypted').value = '1';
  document.forms[0].submit();
});
</script>
</body></html>
"""

MENU_PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>教务系统主页</title></head><body>
<h2>教务系统主页（登录成功）</h2>
<ul>
  <li><a href="/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151">信息查询 - 学生课表查询</a></li>
  <li>我的课程</li>
</ul>
</body></html>
"""

TIMETABLE_PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>学生课表查询</title></head><body>
<h2>学生课表查询</h2>
<input type="hidden" id="csrftoken" name="csrftoken" value="{csrf}">
<form>
  <label>学年 <select id="xnm"><option value="2026" selected>2026-2027</option><option value="2025">2025-2026</option><option value="2024">2024-2025</option></select></label>
  <label>学期 <input id="xqm" value="3"></label>
</form>
<div id="kb">（这里由 App 注入的脚本调接口填充）</div>
</body></html>
"""

# 「我的」页取数用的只读页（**占位符数据**，不是任何真人的信息）。
PROFILE_PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>学生个人信息</title></head><body>
<h2>学生个人信息（本地假站）</h2>
<table>
<tr><th>姓名</th><td>张三</td></tr>
<tr><th>学号</th><td>2023000000</td></tr>
<tr><th>学院名称</th><td>示例学院</td></tr>
<tr><th>专业名称</th><td>示例专业</td></tr>
<tr><th>班级名称</th><td>示例2301</td></tr>
</table>
</body></html>
"""

GRADES_PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>学生成绩查询</title></head><body>
<h2>学生成绩查询（本地假站）</h2>
<input type="hidden" id="csrftoken" name="csrftoken" value="{csrf}">
<table>
<tr><th>课程名称</th><th>成绩</th></tr>
<tr><td>高等数学</td><td>92</td></tr>
</table>
</body></html>
"""

EXAMS_PAGE = """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<title>考试信息查询</title></head><body>
<h2>考试信息查询（本地假站）</h2>
<input type="hidden" id="csrftoken" name="csrftoken" value="{csrf}">
<table>
<tr><th>课程名称</th><th>考试时间</th></tr>
<tr><td>高等数学</td><td>2026-01-05 09:00</td></tr>
</table>
</body></html>
"""

# 模拟正方在「缺少/错误 CSRF 令牌」时返回的页面：HTTP 200 + 一张标题为
# 「错误提示」的 HTML，而不是 4xx。真实站点上用户看到的就是这个页面（实测 2204 字节）。
# 这里生成同样的 2204 字节，避免因为「响应不是 JSON」这种表象掩盖真正的原因。
_CSRF_ERROR_PAGE = """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<title>错误提示</title>
<style>
body{font-family:-apple-system,"Microsoft YaHei",sans-serif;margin:40px;color:#333}
.box{max-width:680px;margin:0 auto;padding:28px 32px;border:1px solid #ddd;border-radius:6px}
h1{font-size:20px;margin:0 0 16px}
p{line-height:1.8;margin:8px 0}
a{color:#1a73e8}
</style>
</head>
<body>
<div class="box">
<h1>错误提示</h1>
<p>您的请求参数有误，或页面已经失效，请返回后重新操作。</p>
<p>如果问题仍然存在，请退出教务系统后重新登录。</p>
<p><a href="/jwglxt/xtgl/index_initMenu.html">返回首页</a></p>
</div>
</body>
</html>
"""


def csrf_error_page() -> bytes:
    """生成和真实站点同样大小的「错误提示」页（2204 字节）。"""
    data = _CSRF_ERROR_PAGE.encode("utf-8")
    target = 2204
    if len(data) < target:
        data += b"<!--" + b"x" * (target - len(data) - 7) + b"-->"
    return data


CSRF_ERROR_PAGE = csrf_error_page()

# 会话「代数」：/__expire 让它 +1，模拟「登录过期」——旧的 FAKESESSION cookie 随即失效。
# 只给自动化测试用，真实站点没有这个东西。
SESSION = {"gen": 0, "logins": 0, "csrfRejected": 0}


def login_page(error: str = "") -> bytes:
    return LOGIN_PAGE.replace("{error}", error).encode("utf-8")


def page_token(kind: str) -> str:
    """给成绩 / 考试 / 课表页发一个会话内的 CSRF 令牌（测试用，不是安全实现）。"""
    tokens = SESSION.setdefault("tokens", {})
    if kind not in tokens:
        tokens[kind] = uuid.uuid4().hex
    return tokens[kind]


def html_page(template: str, kind: str) -> bytes:
    return template.replace("{csrf}", page_token(kind)).encode("utf-8")


class Handler(BaseHTTPRequestHandler):
    server_version = "FakeJw/1.0"

    def log_message(self, fmt, *args):  # 不打印表单内容，避免把测试账号密码写进日志
        sys.stderr.write("[fake-jw] %s\n" % (fmt % args))

    def _send(self, code: int, body: bytes, ctype: str = "text/html; charset=utf-8"):
        # --delay：每个响应前睡这么多秒。只为 UI 测试能抓到「读取中」的中间态，默认 0。
        if ARGS.delay > 0:
            time.sleep(ARGS.delay)
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _redirect(self, location: str):
        self.send_response(302)
        self.send_header("Location", location)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _has_session(self) -> bool:
        return ("FAKESESSION=%d" % SESSION["gen"]) in (self.headers.get("Cookie") or "")

    def _needs_session(self, body: bytes, ctype: str = "text/html; charset=utf-8"):
        """有会话就给页面，没有就像真实教务一样 302 回登录页。"""
        if not self._has_session():
            self._redirect("/jwglxt/xtgl/login_slogin.html")
            return
        self._send(200, body, ctype)

    def do_GET(self):
        global SELECTION_CLOSED
        path = urllib.parse.urlparse(self.path).path
        if ARGS.tools_demo and path.endswith('/cdjy/cdjy_cxKxcdlb.html'):
            self._needs_session(ROOM_OPTIONS.read_bytes())
        elif ARGS.tools_demo and ('/cdjy/' in path or '/query/query_cxEjjxcdlbList.html' in path):
            query = {k: v[0] for k, v in urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query).items()}
            self._needs_session(rooms_reply(path, query), 'application/json')
        elif ARGS.tools_demo and path.endswith('/xspjgl/xspj_cxXspjIndex.html'):
            self._needs_session(b"<input id='csrftoken' value='fake-eval-csrf'><table id='tempGrid'></table>")
        elif ARGS.selection_demo and path.endswith('/__selection_close'):
            SELECTION_CLOSED = True
            self._send(200, b'closed')
        elif ARGS.selection_demo and path.endswith('/xsxk/zzxkyzb_cxZzxkYzbIndex.html'):
            self._needs_session(selection_index())
        elif path.endswith("/__stats"):
            self._send(200, json.dumps(SESSION).encode(), "application/json")
        elif path.endswith("/xtgl/login_getPublicKey.html") and RSA_KEY:
            self._send(200, json.dumps({k: RSA_KEY[k] for k in ("modulus", "exponent")}).encode(), "application/json")
        elif path.endswith("/__publish") or path.endswith("/__unpublish"):
            # 测试专用：切换 --academic-demo 当前学期是否「已发布」新成绩和考试安排。
            SESSION["published"] = path.endswith("/__publish")
            self._send(200, b"published" if SESSION["published"] else b"unpublished")
        elif path.endswith("/__expire"):
            # 测试专用：让当前会话立刻失效（模拟登录过期），客户端会拿到登录页。
            SESSION["gen"] += 1
            self._send(200, b"expired")
        elif path.endswith("/xtgl/login_slogin.html"):
            # 永远给登录表单：这样 App 每次打开登录页都能自动填账号、走一遍登录
            self._send(200, login_page())
        elif path.endswith("/xtgl/index_initMenu.html"):
            self._needs_session(MENU_PAGE.encode("utf-8"))
        elif path.endswith("/kbdy/bjkbdy_cxBjkbdyIndex.html"):
            self._needs_session(CLASS_PAGE.encode("utf-8"))
        elif path.endswith("/xtgl/comm_cxZydmList.html") or path.endswith("/xtgl/comm_cxBjdmList.html"):
            query = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            rows = [] if query.get("jg_id") == ["EMPTY"] else (
                [{"zyh_id": "MAJOR", "zymc": "示例专业"}] if "Zydm" in path else
                [{"bh_id": "CLASS_A", "bj": "示例2024-3班"}, {"bh_id": "CLASS_B", "bj": "示例2024-4班"}]
            )
            self._needs_session(json.dumps(rows, ensure_ascii=False).encode("utf-8"), "application/json")
        elif path.endswith("/kbcx/xskbcx_cxXskbcxIndex.html"):
            self._needs_session(html_page(TIMETABLE_PAGE, "timetable"))
        elif path.endswith("/kbcx/xskbcx_cxXsgrkb.html"):
            self._needs_session(json.dumps({"kbList": []}).encode("utf-8"), "application/json")
        elif path.endswith("/xsxxxggl/xsgrxxwh_cxXsgrxx.html"):
            # --empty-profile：个人信息页回错误页，验证课表接口 xsxx 的兜底
            # 不会让「我的」页名片变成「未获取」。
            if ARGS.empty_profile:
                body = "<html><body><h1>错误提示</h1><p>个人信息暂时不可用</p></body></html>"
                self._needs_session(body.encode("utf-8"))
            else:
                self._needs_session(PROFILE_PAGE.encode("utf-8"))
        elif path.endswith("/cjcx/cjcx_cxDgXscj.html"):
            self._needs_session(html_page(GRADES_PAGE, "grades"))
        elif path.endswith("/kwgl/kscx_cxXsksxxIndex.html"):
            self._needs_session(html_page(EXAMS_PAGE, "exams"))
        else:
            self._send(404, b"not found")

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8", "replace")
        form = {k: v[0] for k, v in urllib.parse.parse_qs(raw, keep_blank_values=True).items()}

        if ARGS.tools_demo and ('/cdjy/' in path or '/xspjgl/' in path):
            if not self._has_session():
                self._redirect("/jwglxt/xtgl/login_slogin.html"); return
            if '/cdjy/' in path:
                self._send(200, rooms_reply(path, form), 'application/json'); return
            if path.endswith('xspj_cxXspjIndex.html'):
                body = json.dumps({'items': eval_rows(), 'totalResult': len(EVAL_COURSES)}, ensure_ascii=False).encode()
                self._send(200, body, 'application/json'); return
            if path.endswith('xspj_cxXspjDisplay.html'):
                self._send(200, eval_page(form)); return
            if path.endswith('xspj_bcXspj.html') or path.endswith('xspj_tjXspj.html'):
                self._send(200, eval_write(path, form), 'application/json'); return
            self._send(404, b'not found'); return

        if ARGS.selection_demo and '/xsxk/' in path:
            body, ctype = selection_reply(path, form) if self._has_session() else (b'', 'text/html')
            self._needs_session(body, ctype)
            return

        if path.endswith("/kbdy/bjkbdy_cxBjkbdyTjkbList.html") or path.endswith("/kbdy/bjkbdy_cxBjKb.html"):
            if not self._has_session():
                self._redirect("/jwglxt/xtgl/login_slogin.html"); return
            if (form.get("csrftoken") != "fake-class-csrf" or self.headers.get("X-Requested-With") != "XMLHttpRequest"
                    or "gnmkdm=N214505" not in (self.headers.get("Referer") or "")):
                self._send(400, b"invalid class query context"); return
            SESSION.setdefault("classQueries", []).append({"path": path, "classId": form.get("bh_id"), "year": form.get("xnm"), "term": form.get("xqm")})
            class_id = form.get("bh_id", "")
            if path.endswith("TjkbList.html"):
                row = {key: form.get(key, "") for key in ("xnm", "xqm", "xqh_id", "njdm_id", "zyh_id", "bh_id")}
                row.update({"bj": "示例2024-3班" if class_id == "CLASS_A" else "示例2024-4班", "xnmc": "2026-2027", "xqmmc": "1", "tjkbzdm": "1", "tjkbzxsdm": "0"})
                rows = [row] if class_id in ("CLASS_A", "CLASS_B") and form.get("xnm") == "2026" and form.get("xqm") == "3" else []
                body = {"items": rows, "totalPage": 1}
            else:
                fixture = pathlib.Path(__file__).resolve().parent.parent / "core/src/jvmTest/resources/jw_class_schedule.json"
                body = json.loads(fixture.read_text(encoding="utf-8"))
            self._send(200, json.dumps(body, ensure_ascii=False).encode("utf-8"), "application/json"); return

        if path.endswith("/kbcx/xskbcx_cxXsgrkb.html"):
            if not self._has_session():
                self._redirect("/jwglxt/xtgl/login_slogin.html")
                return
            self._send(200, SAMPLE.encode("utf-8"), "application/json")
            return

        if path.endswith("/cjcx/cjcx_cxDgXscj.html") or path.endswith("/kwgl/kscx_cxXsksxxIndex.html"):
            kind = "grades" if "/cjcx/" in path else "exams"
            header = self.headers.get("X-CSRF-TOKEN") or ""
            param = form.get("csrftoken") or ""
            SESSION.setdefault("queries", []).append({
                "kind": kind,
                "year": form.get("xnm"),
                "term": form.get("xqm"),
                "csrfHeader": header,
                "csrfParam": param,
                "referer": self.headers.get("Referer") or "",
            })
            # --reject-queries：不管令牌对不对，查询都回「错误提示」页。
            # 用于复现「服务端拒绝 / 账号无权限 / 参数不被接受」这一支，
            # 也用来验证 App 的诊断面板真的能把错误页正文和本次参数抓下来。
            if ARGS.reject_queries:
                SESSION["queryRejected"] = SESSION.get("queryRejected", 0) + 1
                self._send(200, CSRF_ERROR_PAGE)
                return
            # --require-csrf 打开后，成绩/考试查询必须带上该页面的令牌：
            # 优先校验 X-CSRF-TOKEN 头，也接受 csrftoken 表单参数（有些学校只认参数）。
            # 两者都缺失/不匹配时和真实正方一样回 200 +「错误提示」HTML 页。
            expected = page_token(kind)
            if ARGS.require_csrf and header != expected and param != expected:
                SESSION["csrfRejected"] = SESSION.get("csrfRejected", 0) + 1
                self._send(200, CSRF_ERROR_PAGE)
                return
            if ARGS.academic_demo:
                year, term = form.get("xnm"), form.get("xqm")
                rows = []
                published = SESSION.get("published", False)
                if (year, term) == ("2026", "3") and kind == "exams":
                    today = datetime.now(timezone(timedelta(hours=8))).date()
                    tomorrow = today + timedelta(days=1)
                    if not published:
                        rows = [{"kcmc": "高等数学", "kssj": str(tomorrow) + "(09:00-11:00)", "cdmc": "示例教学楼 201", "ksfs": "笔试"},
                                {"kcmc": "大学英语", "kssj": "待公布", "cdmc": "", "ksfs": "机考"}]
                    else:
                        rows = [{"kcmc": "高等数学", "kssj": str(tomorrow) + "(09:00-11:00)", "cdmc": "示例教学楼 305", "ksfs": "笔试"},
                                {"kcmc": "大学英语", "kssj": str(today + timedelta(days=9)) + "(14:00-16:00)", "cdmc": "示例教学楼 118", "ksfs": "机考"},
                                {"kcmc": "线性代数", "kssj": str(today + timedelta(days=12)) + "(09:00-11:00)", "cdmc": "示例教学楼 402", "ksfs": "笔试"}]
                elif (year, term) == ("2026", "3") and kind == "grades" and published:
                    rows = [{"kcmc": name, "cj": score, "xf": credit, "jd": point, "kcxzmc": "必修", "xnmmc": "2026-2027", "xqmmc": "1"}
                            for name, score, credit, point in (("思想道德与法治", "88", "3", "3.8"), ("大学物理实验", "优秀", "1", "4.5"))]
                elif (year, term) == ("2025", "12"):
                    rows = ([{"kcmc": name, "cj": score, "xf": "4", "jd": "3.7", "kcxzmc": "必修", "xnmmc": "2025-2026", "xqmmc": "2"}
                             for name, score in (("高等数学", "92"), ("大学英语", "优秀"), ("线性代数", "58"))] if kind == "grades" else
                            [{"kcmc": "高等数学", "kssj": "2026-06-25(09:00-11:00)", "cdmc": "示例教室", "ksfs": "笔试"}])
                self._needs_session(json.dumps({"items": rows, "totalPage": 1}, ensure_ascii=False).encode("utf-8"), "application/json")
                return
            row = {"kcmc": "高等数学", "cj": "92", "xf": "4", "jd": "3.7", "kcxzmc": "必修", "xnmmc": "2026-2027", "xqmmc": "1", "kssj": "2026-12-25 09:00", "cdmc": "示例教室", "ksfs": "笔试", "jsxx": "示例教师"}
            self._needs_session(json.dumps({"items": [row], "totalPage": 1}, ensure_ascii=False).encode("utf-8"), "application/json")
            return

        if path.endswith("/xtgl/login_slogin.html"):
            SESSION["logins"] += 1
            if RSA_KEY and form.get("clientEncrypted") != "1":
                # 仅本地假站：测试私钥由 FakeJwKey.java 临时生成，验证客户端确实使用了 RSA。
                # 此代码不用于生产加解密，也不接触真实学校密钥。
                try:
                    n = int.from_bytes(base64.b64decode(RSA_KEY["modulus"]), "big")
                    d = int.from_bytes(base64.b64decode(RSA_KEY["private_exponent"]), "big")
                    cipher = base64.b64decode(form.get("mm", ""), validate=True)
                    block = pow(int.from_bytes(cipher, "big"), d, n).to_bytes((n.bit_length() + 7) // 8, "big")
                    separator = block.index(b"\x00", 2)
                    if block[:2] != b"\x00\x02" or separator < 10 or form.get("csrftoken") != "fake-csrf":
                        raise ValueError("invalid test RSA block")
                    password = block[separator + 1:].decode("utf-8")
                except Exception:
                    self._send(200, login_page("协议 RSA 或 CSRF 校验失败"))
                    return
            elif form.get("clientEncrypted") != "1":
                # 说明没有人调用页面自己的登录处理（直接拼了 POST）
                self._send(200, login_page("没有经过页面自己的登录处理"))
                return
            else:
                try:
                    decoded = base64.b64decode(form.get("mm", "")).decode("utf-8")
                except Exception:
                    decoded = ""
                if not decoded.startswith("JF:"):
                    self._send(200, login_page("密码没有经过页面自己的加密"))
                    return
                password = decoded[3:]
            if (
                form.get("yhm", "").strip() == ARGS.user
                and password == ARGS.password
            ):
                # 新会话重新发页面令牌；旧令牌随旧会话一起作废。
                SESSION["tokens"] = {}
                # 登录成功：跳转离开 login_slogin（App 靠这个判定成功）
                self.send_response(302)
                self.send_header("Location", "/jwglxt/xtgl/index_initMenu.html")
                self.send_header("Set-Cookie", "FAKESESSION=%d; Path=/" % SESSION["gen"])
                self.send_header("Content-Length", "0")
                self.end_headers()
            else:
                self._send(200, login_page("用户名或密码错误"))
            return

        self._send(404, b"not found")


def main():
    global ARGS, SAMPLE, RSA_KEY
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--user", default="testuser")
    parser.add_argument("--password", default="fakepass123")
    parser.add_argument("--rsa-key", default="", help="FakeJwKey.java 生成的临时测试密钥 JSON；启用原生协议登录验证")
    parser.add_argument("--academic-demo", action="store_true", help="分学期的成绩、倒计时、待公布与空列表测试数据")
    parser.add_argument("--selection-demo", action="store_true", help="纯本地选课助手 UI 验证；不连接学校")
    parser.add_argument("--tools-demo", action="store_true", help="纯本地空闲教室 + 教学评价 UI 验证（编造数据）；不连接学校")
    parser.add_argument(
        "--require-csrf",
        action="store_true",
        help="成绩/考试查询要求页面里的 CSRF 令牌；缺失时回 200 +「错误提示」页（复现真实站点）",
    )
    parser.add_argument(
        "--reject-queries",
        action="store_true",
        help="成绩/考试查询总是回 200 +「错误提示」页（复现服务端拒绝 / 无权限；验证诊断面板）",
    )
    parser.add_argument(
        "--empty-profile",
        action="store_true",
        help="个人信息页回错误页（验证课表 xsxx 兜底，名片不显示「未获取」）",
    )
    parser.add_argument(
        "--delay",
        type=float,
        default=0.0,
        help="每个响应前睡这么多秒，方便 UI 测试抓「读取中」的中间态",
    )
    parser.add_argument(
        "--sample",
        default=str(
            pathlib.Path(__file__).resolve().parent.parent
            / "core/src/jvmTest/resources/jw_kblist.json"
        ),
    )
    ARGS = parser.parse_args()
    SAMPLE = pathlib.Path(ARGS.sample).read_text(encoding="utf-8")
    RSA_KEY = json.loads(pathlib.Path(ARGS.rsa_key).read_text(encoding="utf-8")) if ARGS.rsa_key else None
    server = ThreadingHTTPServer((ARGS.host, ARGS.port), Handler)
    print("[fake-jw] listening on %s:%d (安卓 10.0.2.2:%d / iOS 127.0.0.1:%d)"
          % (ARGS.host, ARGS.port, ARGS.port, ARGS.port))
    server.serve_forever()


if __name__ == "__main__":
    main()
