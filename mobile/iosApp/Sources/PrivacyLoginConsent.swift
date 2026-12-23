import SwiftUI
import SharedCore

struct PrivacyLoginConsent: View {
    @Binding var agreed: Bool
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button { agreed.toggle() } label: {
                Label("我已阅读并同意", systemImage: agreed ? "checkmark.square.fill" : "square")
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("privacy-login-checkbox")
            .accessibilityValue(agreed ? "已勾选" : "未勾选")
            Link("《隐私政策》", destination: URL(string: AppPrivacyPolicy.shared.URL)!)
        }
        .font(.footnote)
    }
}
