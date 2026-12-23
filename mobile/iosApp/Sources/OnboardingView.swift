import SwiftUI
import SharedCore

/// 首次打开的新手引导（2026-11-01，HANDOFF 第 107 节）：欢迎 → 校园小事 → 登录一次。
///
/// 文案、图标、顺序都在 :core `Onboarding.kt`，和安卓 `OnboardingScreen.kt` 同一份；这里只排版。
/// 右上角随时「跳过」，最后一页直接给「登录教务」。2026-11-07 起 iOS 也有成绩页、早上的成绩检查和排名
/// （HANDOFF 第 119 节），第 3 页和安卓列同样四项（`onboardingPerks(gradesTab: true)` / `onboardingPrivacy(ranking: true)`）。
struct OnboardingView: View {
    var onLogin: () -> Void
    var onFinish: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.themeAccent) private var accent
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var page = 0

    private let pages = OnboardingPage.entries
    private let copy = OnboardingCopy.shared
    private var isLast: Bool { page == pages.count - 1 }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Spacer(minLength: 0)
                if !isLast {
                    Button(copy.SKIP, action: onFinish)
                        .font(.body)
                        .foregroundStyle(Color.ctSecondary)
                        .padding(.horizontal, 20)
                        .accessibilityIdentifier("onboarding-skip")
                        .transition(.opacity)
                }
            }
            .frame(height: 44)

            TabView(selection: $page) {
                ForEach(Array(pages.enumerated()), id: \.offset) { index, entry in
                    pageView(entry).tag(index)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))

            VStack(spacing: 18) {
                dots
                Button {
                    if isLast {
                        onLogin()
                    } else {
                        withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.3)) { page += 1 }
                    }
                } label: {
                    Text(isLast ? copy.LOGIN : copy.NEXT)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(scheme == .dark ? CT.ink900 : Color.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 54)
                        .background(
                            scheme == .dark ? CT.accent : CT.accentSolid,
                            in: RoundedRectangle(cornerRadius: CT.radiusMd, style: .continuous)
                        )
                        .contentTransition(.opacity)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("onboarding-primary")
                // 只在最后一页出现；前两页留着同样的高度，翻页时上面的内容不跳
                ZStack {
                    if isLast {
                        Button(copy.BROWSE, action: onFinish)
                            .font(.body)
                            .foregroundStyle(Color.ctSecondary)
                            .accessibilityIdentifier("onboarding-browse")
                            .transition(.opacity)
                    }
                }
                .frame(height: 44)
            }
            .padding(.horizontal, 24)
            .padding(.top, 10)
            .padding(.bottom, 4)
        }
        .background(CT.base(scheme).ignoresSafeArea())
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: page)
    }

    // MARK: - 页

    @ViewBuilder
    private func pageView(_ entry: OnboardingPage) -> some View {
        let centered = entry == .welcome
        GeometryReader { geo in
            ScrollView(showsIndicators: false) {
                VStack(alignment: centered ? .center : .leading, spacing: 0) {
                    switch entry {
                    case .welcome: welcomePage(entry)
                    case .campus: campusPage(entry)
                    default: loginPage(entry)
                    }
                }
                .padding(.horizontal, 24)
                .padding(.vertical, 8)
                // 内容不够高时：欢迎页居中，另两页靠上；太高（小屏 / 大字号）就能滚
                .frame(
                    maxWidth: .infinity,
                    minHeight: geo.size.height,
                    alignment: centered ? .center : .topLeading
                )
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    private func header(_ entry: OnboardingPage, centered: Bool = false) -> some View {
        VStack(alignment: centered ? .center : .leading, spacing: 10) {
            Kicker(text: entry.kicker, color: accent.ctAsTextAccent)
            Text(entry.title)
                .font(.system(size: 32, weight: .regular, design: .serif))
                .multilineTextAlignment(centered ? .center : .leading)
            if !entry.body.isEmpty {
                Text(entry.body)
                    .font(.subheadline)
                    .foregroundStyle(Color.ctSecondary)
                    .multilineTextAlignment(centered ? .center : .leading)
            }
        }
    }

    // MARK: 第 1 页：欢迎

    @ViewBuilder
    private func welcomePage(_ entry: OnboardingPage) -> some View {
        welcomeArt
        header(entry, centered: true)
            .padding(.top, 30)
    }

    /// 环绕小猫的四个功能：角度（度，0 = 正右、顺时针）和一点点歪，像贴纸。和安卓同一套参数。
    private static let orbit: [(path: String, tone: IconTone, angle: Double, tilt: Double)] = [
        (ProfileIconGeometry.shared.TIMETABLE, .clay, -140, -8),
        (ProfileIconGeometry.shared.GRADES, .sage, -38, 6),
        (ProfileIconGeometry.shared.CHARGE, .ochre, 36, -5),
        (ProfileIconGeometry.shared.CHAT, .slate, 144, 7),
    ]
    private static let orbitOuter: CGFloat = 106
    private static let orbitInner: CGFloat = 72
    private static let warmShadow = Color(red: 0x7A / 255, green: 0x6B / 255, blue: 0x52 / 255)

    private var welcomeArt: some View {
        // 四个贴纸轻轻上下浮（6 秒一圈）；系统「减少动态效果」时不动
        TimelineView(.animation(paused: reduceMotion)) { context in
            let phase: Double = reduceMotion
                ? 0
                : context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 6) / 6 * 2 * .pi
            ZStack {
                Circle()
                    .fill(RadialGradient(
                        colors: [accent.opacity(scheme == .dark ? 0.22 : 0.14), .clear],
                        center: .center, startRadius: 0, endRadius: Self.orbitOuter + 24
                    ))
                    .frame(width: (Self.orbitOuter + 24) * 2, height: (Self.orbitOuter + 24) * 2)
                Circle()
                    .stroke(Color.ctSecondary.opacity(0.3), style: StrokeStyle(lineWidth: 1, dash: [5, 7]))
                    .frame(width: Self.orbitOuter * 2, height: Self.orbitOuter * 2)
                Circle()
                    .stroke(Color.ctSecondary.opacity(0.3), lineWidth: 1)
                    .frame(width: Self.orbitInner * 2, height: Self.orbitInner * 2)
                // 轨道上两颗小点，让画面有「在转」的感觉
                Circle().fill(accent).frame(width: 6, height: 6).offset(y: -Self.orbitInner)
                Circle().fill(accent).frame(width: 5, height: 5).offset(y: Self.orbitOuter)
                appMark
                ForEach(Array(Self.orbit.enumerated()), id: \.offset) { index, chip in
                    let radians = chip.angle * .pi / 180
                    let float = CGFloat(sin(phase + Double(index) * 1.6) * 4)
                    sticker(path: chip.path, tone: chip.tone)
                        .rotationEffect(.degrees(chip.tilt))
                        .offset(
                            x: Self.orbitOuter * CGFloat(cos(radians)),
                            y: Self.orbitOuter * CGFloat(sin(radians)) + float
                        )
                }
            }
            .frame(width: 264, height: 264)
        }
        .accessibilityHidden(true)
    }

    /// App 图标本体：白底圆角方块 + 小猫（`AppMark` 是 App 图标缩小的一份）。
    private var appMark: some View {
        Image("AppMark")
            .resizable()
            .interpolation(.high)
            .frame(width: 104, height: 104)
            .clipShape(RoundedRectangle(cornerRadius: 30, style: .continuous))
            .shadow(color: Self.warmShadow.opacity(scheme == .dark ? 0 : 0.22), radius: 12, y: 6)
    }

    private func sticker(path: String, tone: IconTone) -> some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        return IconChip(path: path, tone: tone, size: 38, iconSize: 21)
            .frame(width: 50, height: 50)
            .background(CT.contentSolid(scheme), in: shape)
            .overlay(shape.strokeBorder(CT.contentCardStroke(scheme), lineWidth: 1))
            .shadow(color: Self.warmShadow.opacity(scheme == .dark ? 0 : 0.18), radius: 6, y: 3)
    }

    // MARK: 第 2 页：校园小事

    @ViewBuilder
    private func campusPage(_ entry: OnboardingPage) -> some View {
        header(entry).padding(.top, 16)
        let features = OnboardingFeature.entries
        Grid(horizontalSpacing: 12, verticalSpacing: 12) {
            ForEach(Array(stride(from: 0, to: features.count, by: 2)), id: \.self) { start in
                GridRow {
                    ForEach(features[start..<min(start + 2, features.count)], id: \.self) { feature in
                        featureCard(feature)
                    }
                }
            }
        }
        .padding(.top, 22)
        HStack(spacing: 10) {
            ProfileGlyph(path: ProfileIconGeometry.shared.PULL_DOWN, size: 20)
                .foregroundStyle(accent.ctAsTextAccent)
            Text(copy.PULL_TIP)
                .font(.caption)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(
            accent.opacity(scheme == .dark ? 0.18 : 0.10),
            in: RoundedRectangle(cornerRadius: CT.radiusMd, style: .continuous)
        )
        .padding(.top, 12)
    }

    private func featureCard(_ feature: OnboardingFeature) -> some View {
        let colors = feature.tone.colors(scheme: scheme, accent: accent)
        return VStack(alignment: .leading, spacing: 0) {
            IconChip(path: feature.iconPath, tone: feature.tone, size: 38, iconSize: 21)
            Text(feature.title)
                .font(.subheadline.weight(.semibold))
                .padding(.top, 12)
            Text(feature.subtitle)
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 3)
            Spacer(minLength: 10)
            Text(feature.place)
                .font(.caption2)
                .foregroundStyle(colors.content)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(colors.container.opacity(0.7), in: Capsule())
        }
        .padding(14)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .contentCard(cornerRadius: CT.radiusLg)
    }

    // MARK: 第 3 页：登录一次

    @ViewBuilder
    private func loginPage(_ entry: OnboardingPage) -> some View {
        header(entry).padding(.top, 16)
        let perks = OnboardingKt.onboardingPerks(gradesTab: true)
        VStack(spacing: 0) {
            ForEach(Array(perks.enumerated()), id: \.offset) { index, perk in
                HStack(spacing: 14) {
                    IconChip(path: perk.iconPath, tone: perk.tone)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(perk.title).font(.subheadline.weight(.semibold))
                        Text(perk.subtitle)
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                if index < perks.count - 1 {
                    Divider().padding(.leading, 66)
                }
            }
        }
        .contentCard(cornerRadius: CT.radiusLg)
        .padding(.top, 20)
        HStack(alignment: .top, spacing: 8) {
            ProfileGlyph(path: ProfileIconGeometry.shared.LOCK, size: 15)
                .foregroundStyle(Color.ctSecondary)
                .padding(.top, 1)
            Text(OnboardingKt.onboardingPrivacy(ranking: true))
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 4)
        .padding(.top, 14)
    }

    // MARK: - 页码

    private var dots: some View {
        HStack(spacing: 6) {
            ForEach(0..<pages.count, id: \.self) { index in
                Capsule()
                    .fill(index == page ? (scheme == .dark ? CT.accent : CT.accentSolid) : Color.ctSecondary.opacity(0.3))
                    .frame(width: index == page ? 22 : 6, height: 6)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("第 \(page + 1) 页，共 \(pages.count) 页")
    }
}
