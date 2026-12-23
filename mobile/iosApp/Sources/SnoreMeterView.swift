import SwiftUI
import AVFoundation
import UIKit

/// 舍友呼噜分贝仪：用手机麦克风估算环境声压级。
///
/// 手机麦克风没有校准，所以显示的是相对估算值（dBFS + 固定偏移），不是专业声级计。
/// 只读环境音量，不保存、不上传音频。
@MainActor
final class SnoreMeterModel: NSObject, ObservableObject {
    @Published var db: Double = 30
    @Published var peak: Double = 0
    @Published var average: Double = 0
    @Published var samples: Int = 0
    @Published var recording = false
    @Published var error = ""
    @Published var permissionDenied = false

    private var recorder: AVAudioRecorder?
    private var timer: Timer?
    private var sum: Double = 0

    func start() {
        AVAudioApplication.requestRecordPermission { [weak self] granted in
            Task { @MainActor in
                guard let self else { return }
                if granted {
                    self.beginRecording()
                } else {
                    self.permissionDenied = true
                    self.error = "麦克风权限被拒绝，无法测量"
                }
            }
        }
    }

    private func beginRecording() {
        error = ""
        permissionDenied = false
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: [])
            try session.setActive(true)
            let url = FileManager.default.temporaryDirectory
                .appendingPathComponent("snore-meter.m4a")
            let settings: [String: Any] = [
                AVFormatIDKey: Int(kAudioFormatMPEG4AAC),
                AVSampleRateKey: 44_100,
                AVNumberOfChannelsKey: 1,
                AVEncoderAudioQualityKey: AVAudioQuality.low.rawValue,
            ]
            let recorder = try AVAudioRecorder(url: url, settings: settings)
            recorder.isMeteringEnabled = true
            guard recorder.record() else {
                error = "麦克风打不开，可能被其他应用占用"
                return
            }
            self.recorder = recorder
            sum = 0
            samples = 0
            peak = 0
            average = 0
            db = 30
            recording = true
            timer?.invalidate()
            timer = Timer.scheduledTimer(withTimeInterval: 0.12, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.sample() }
            }
        } catch {
            self.error = "麦克风打不开：" + error.localizedDescription
            recording = false
        }
    }

    private func sample() {
        guard let recorder, recording else { return }
        recorder.updateMeters()
        let power = Double(recorder.averagePower(forChannel: 0))
        let value = min(110, max(30, power + 100))
        db = value
        peak = max(peak, value)
        sum += value
        samples += 1
        average = sum / Double(samples)
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        recorder?.stop()
        recorder = nil
        recording = false
        try? AVAudioSession.sharedInstance().setActive(
            false,
            options: .notifyOthersOnDeactivation
        )
    }

    func clear() {
        peak = 0
        average = 0
        samples = 0
        db = 30
    }
}

struct SnoreMeterView: View {
    let active: Bool
    let onBack: () -> Void

    @StateObject private var meter = SnoreMeterModel()
    @Environment(\.colorScheme) private var scheme
    @Environment(\.primaryTabClearance) private var tabClearance
    @Environment(\.themeAccent) private var accent
    @Environment(\.openURL) private var openURL

    var body: some View {
        ScrollView {
            PullableScrollMark()
            LazyVStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center) {
                    Button(action: onBack) {
                        Image(systemName: "chevron.left").font(.title3)
                    }
                    .frame(width: 40, height: 44)
                    .accessibilityLabel("返回小工具")
                    VStack(alignment: .leading, spacing: 4) {
                        Text("舍友呼噜分贝仪")
                            .font(.system(.largeTitle, design: .serif))
                        Text("手机麦克风估算，不是专业声级计")
                            .font(.caption)
                            .foregroundStyle(Color.ctSecondary)
                    }
                }
                .padding(.top, 10)

                if meter.permissionDenied {
                    permissionCard
                } else {
                    gaugeCard
                    HStack(spacing: 10) {
                        statCard("峰值", "\(Int(meter.peak)) dB")
                        statCard("平均", meter.samples == 0 ? "—" : "\(Int(meter.average)) dB")
                        statCard("采样", meter.samples == 0 ? "—" : "\(meter.samples)")
                    }
                    Button {
                        if meter.recording { meter.stop() } else { meter.start() }
                    } label: {
                        Text(meter.recording ? "停止测量" : "开始测量")
                            .font(.headline)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(accent)
                    if !meter.error.isEmpty {
                        Text(meter.error)
                            .font(.caption)
                            .foregroundStyle(CT.danger)
                    }
                    if meter.peak > 0 && !meter.recording {
                        Button("清零") { meter.clear() }
                            .font(.subheadline)
                    }
                }

                Text("读数来自麦克风增益，受手机型号、距离和风噪影响，只能用来比较「吵不吵」；舍友睡觉时请别把手机贴太近。")
                    .font(.caption2)
                    .foregroundStyle(Color.ctTertiary)
                    .padding(.horizontal, 4)
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 24 + tabClearance)
        }
        .onChange(of: active) { _, isActive in
            if !isActive { meter.stop() }
        }
        .onDisappear { meter.stop() }
    }

    private var gaugeCard: some View {
        let progress = min(1, max(0, (meter.db - 30) / 80))
        return VStack(spacing: 10) {
            ZStack {
                Circle()
                    .trim(from: 0, to: 0.75)
                    .stroke(CT.face(scheme), style: StrokeStyle(lineWidth: 18, lineCap: .round))
                    .rotationEffect(.degrees(135))
                Circle()
                    .trim(from: 0, to: 0.75 * progress)
                    .stroke(accent, style: StrokeStyle(lineWidth: 18, lineCap: .round))
                    .rotationEffect(.degrees(135))
                VStack(spacing: 0) {
                    Text("\(Int(meter.db))")
                        .font(.system(size: 54, weight: .semibold, design: .serif))
                    Text("dB（估算）")
                        .font(.caption)
                        .foregroundStyle(Color.ctSecondary)
                }
            }
            .frame(width: 220, height: 220)
            .padding(.top, 8)
            Text(snoreLabel(meter.db))
                .font(.headline)
                .foregroundStyle(accent)
            ProgressView(value: progress)
                .tint(accent)
        }
        .frame(maxWidth: .infinity)
        .padding(18)
        .contentCard()
    }

    private var permissionCard: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("需要麦克风权限").font(.headline)
            Text("分贝仪只读取环境音量，不录音、不上传、不保存音频。")
                .font(.caption)
                .foregroundStyle(Color.ctSecondary)
            Button("去系统设置") {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    openURL(url)
                }
            }
            .buttonStyle(.borderedProminent)
            .tint(accent)
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentCard()
    }

    private func statCard(_ title: String, _ value: String) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.headline)
            Text(title).font(.caption2).foregroundStyle(Color.ctSecondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 12)
        .contentCard()
    }

    private func snoreLabel(_ db: Double) -> String {
        switch db {
        case ..<40: return "安静，舍友还没开始"
        case ..<55: return "轻微，像正常呼吸"
        case ..<70: return "呼噜声已经很明显"
        default: return "雷鸣级，建议戴耳塞"
        }
    }
}
