import Foundation
import UserNotifications

/// Yeni SMS'leri iPhone'da yerel bildirim olarak gosterir.
/// Not: iOS, SMS uygulamasina mesaj yazmaya izin vermez; bildirim bu uygulamanin kendi bildirimidir.
enum Notifier {
    /// Uygulama acilinca bir kez cagrilir. Izin verilmediyse bildirim gorunmez.
    static func requestPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    static func notify(_ sms: Sms) {
        let content = UNMutableNotificationContent()
        content.title = sms.from
        content.body = sms.body
        content.sound = .default
        content.threadIdentifier = sms.from

        // Ayni id ile ikinci kez eklenmez.
        let request = UNNotificationRequest(
            identifier: "sms-\(sms.id)",
            content: content,
            trigger: nil // hemen gonder
        )
        UNUserNotificationCenter.current().add(request)
    }
}

/// Uygulama acikken de bildirimin banner olarak gorunmesi icin.
final class NotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    static let shared = NotificationDelegate()

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .list])
    }
}
