import SwiftUI

struct ContentView: View {
    @StateObject private var receiver = Receiver()
    @State private var showScanner = false

    var body: some View {
        NavigationStack {
            Group {
                if receiver.paired == nil {
                    unpairedView
                } else {
                    messageList
                }
            }
            .navigationTitle("Gelen SMS")
            .toolbar {
                if receiver.paired != nil {
                    Menu {
                        Button("Yeniden eşleştir") { showScanner = true }
                        Button("Eşleşmeyi kaldır", role: .destructive) { receiver.unpair() }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                }
            }
            .sheet(isPresented: $showScanner) {
                QRScanner { text in
                    showScanner = false
                    guard let payload = PairingPayload(text) else {
                        receiver.status = "Geçersiz QR kodu"
                        return
                    }
                    Task { await receiver.pair(payload) }
                }
                .ignoresSafeArea()
            }
        }
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true // ekran kapanmasın, yoklama sürsün
            Notifier.requestPermission()
            receiver.start()
        }
    }

    private var unpairedView: some View {
        VStack(spacing: 16) {
            Image(systemName: "qrcode.viewfinder")
                .font(.system(size: 64))
                .foregroundStyle(.secondary)
            Text("Android'de uygulamanın gösterdiği QR kodunu tara.\nBu işlem tek seferliktir.")
                .multilineTextAlignment(.center)
            Button("QR kodu tara") { showScanner = true }
                .buttonStyle(.borderedProminent)
            Text(receiver.status)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
        }
        .padding()
    }

    private var messageList: some View {
        List {
            Section(footer: Text(receiver.status)) {
                if receiver.messages.isEmpty {
                    Text("Mesaj yok").foregroundStyle(.secondary)
                }
                ForEach(receiver.messages) { m in
                    VStack(alignment: .leading, spacing: 4) {
                        Text(m.from).font(.headline)
                        Text(m.body)
                        Text(Date(timeIntervalSince1970: TimeInterval(m.ts))
                            .formatted(date: .abbreviated, time: .shortened))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }
}
