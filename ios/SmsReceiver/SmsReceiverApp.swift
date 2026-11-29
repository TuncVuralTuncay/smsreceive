import SwiftUI

@main
struct SmsReceiverApp: App {
    init() {
        UNUserNotificationCenter.current().delegate = NotificationDelegate.shared
    }

    var body: some Scene {
        WindowGroup { ContentView() }
    }
}

struct ContentView: View {
    @StateObject private var receiver = Receiver()
    @AppStorage("host") private var host = ""
    @State private var pass = Keychain.get("pass") ?? ""
    @State private var showSettings = false

    var body: some View {
        NavigationStack {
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
                                .font(.caption).foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 2)
                    }
                }
            }
            .navigationTitle("Gelen SMS")
            .toolbar {
                Button { showSettings = true } label: { Image(systemName: "gearshape") }
            }
            .sheet(isPresented: $showSettings) { settings }
        }
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true // ekran kapanmasın, yenileme sürsün
            Notifier.requestPermission()
            if pass.isEmpty { showSettings = true } else { connect() }
        }
    }

    private var settings: some View {
        NavigationStack {
            Form {
                Section(header: Text("Android IP (isteğe bağlı)"),
                        footer: Text("Boş bırakırsan Android otomatik bulunur.")) {
                    TextField("otomatik", text: $host)
                        .keyboardType(.numbersAndPunctuation)
                        .autocorrectionDisabled()
                }
                Section("Ortak parola") {
                    SecureField("Android'dekiyle aynı", text: $pass)
                }
                Button("Kaydet ve bağlan") {
                    Keychain.set(pass, for: "pass")
                    connect()
                    showSettings = false
                }
                .disabled(pass.count < 12)
            }
            .navigationTitle("Ayarlar")
        }
    }

    private func connect() {
        receiver.start(host: host, passphrase: pass)
    }
}
