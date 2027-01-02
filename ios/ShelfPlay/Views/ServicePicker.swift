import SwiftUI

/// Shown once, before the scanner: ShelfPlay works with one music service per person.
struct ServicePicker: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Spacer()
            Wordmark()
            Text("Where do you listen?").font(.title.weight(.bold)).fontDesign(.serif)
            Text("ShelfPlay finds your records in one music service. You can change it later in Settings.")
                .foregroundStyle(Theme.textSecondary)
                .padding(.bottom, 10)
            ForEach(MusicService.allCases) { service in
                Button { model.chooseService(service) } label: {
                    Text(service.displayName).font(.headline).frame(maxWidth: .infinity, minHeight: 50)
                }
                .buttonStyle(.bordered)
            }
            Spacer()
        }
        .padding(24)
        .frame(maxWidth: 480)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Theme.background.ignoresSafeArea())
    }
}
