import Foundation
import SharedCore

/// App Store 审核和本地演示用的离线账号。
///
/// 只在用户主动输入演示凭据时生效；不访问教务、不访问排名服务、不写入任何真实学生数据。
enum DemoAccount {
    static let username = "campus-demo"
    static let password = "offline-demo-only"

    static func matches(_ user: String, _ pass: String) -> Bool {
        user.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == username && pass == password
    }

    @MainActor
    static func install() {
        let courses: [Course] = [
            Course(id: "demo-c1", name: "高等数学", teacher: "张老师", location: "教学楼 A201",
                   weekday: 1, startPeriod: 1, endPeriod: 2, weeks: [], weeksText: "", colorIndex: 0, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c2", name: "大学英语", teacher: "王老师", location: "外语楼 305",
                   weekday: 1, startPeriod: 5, endPeriod: 5, weeks: [], weeksText: "", colorIndex: 1, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c3", name: "数据结构", teacher: "李老师", location: "信息楼 402",
                   weekday: 2, startPeriod: 3, endPeriod: 4, weeks: [], weeksText: "", colorIndex: 2, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c4", name: "大学物理", teacher: "李老师", location: "理科楼 108",
                   weekday: 3, startPeriod: 1, endPeriod: 2, weeks: [], weeksText: "", colorIndex: 3, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c5", name: "操作系统", teacher: "孙老师", location: "信息楼 301",
                   weekday: 3, startPeriod: 5, endPeriod: 6, weeks: [], weeksText: "", colorIndex: 4, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c6", name: "线性代数", teacher: "赵老师", location: "教学楼 A105",
                   weekday: 4, startPeriod: 3, endPeriod: 3, weeks: [], weeksText: "", colorIndex: 5, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c7", name: "计算机网络", teacher: "陈老师", location: "信息楼 205",
                   weekday: 5, startPeriod: 1, endPeriod: 2, weeks: [], weeksText: "", colorIndex: 1, note: "", reminderMinutes: -1, reminderNote: ""),
            Course(id: "demo-c8", name: "体育", teacher: "刘老师", location: "体育馆",
                   weekday: 5, startPeriod: 7, endPeriod: 7, weeks: [], weeksText: "", colorIndex: 2, note: "", reminderMinutes: -1, reminderNote: "")
        ]
        sharedStore.importSchoolCourses(
            imported: courses,
            replace: true,
            semesterName: "2026 秋",
            schoolStartDate: "2026-08-31"
        )

        let now = Int64(Date().timeIntervalSince1970 * 1000)
        sharedJwCache.setProfile(
            profile: JwProfile(name: "演示同学", studentId: "2026000001", college: "演示学院",
                      major: "计算机科学与技术", className: "演示 2301", groups: [], photoPath: ""),
            epochMs: now
        )
        sharedJwCache.setTables(
            grades: [
                JwTable(title: "2025-2026 学年第一学期",
                        headers: ["课程名称", "学分", "成绩", "绩点"],
                        rows: [
                            ["高等数学", "4.0", "92", "4.0"],
                            ["大学英语", "3.0", "88", "3.7"],
                            ["数据结构", "3.5", "90", "3.9"]
                        ])
            ],
            exams: [
                JwTable(title: "期末考试安排",
                        headers: ["考试时间", "课程", "地点"],
                        rows: [
                            ["2026-12-20 09:00", "高等数学", "教学楼 A201"],
                            ["2026-12-22 14:00", "大学英语", "外语楼 305"]
                        ])
            ],
            epochMs: now
        )
        StoreWatcher.shared.revision += 1
    }
}
