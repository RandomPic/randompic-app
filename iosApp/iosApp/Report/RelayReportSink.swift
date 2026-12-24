import Foundation
import Shared

/// Sends a bug report to the relay (decision D4): the only data of the app that goes on internet,
/// and only the text the player read and agreed to send. The request adds the app's key and nothing
/// about the phone.
final class RelayReportSink: NSObject, SwiftReportSink, URLSessionTaskDelegate {
    private let url: URL
    private let key: String
    private let configuration: URLSessionConfiguration
    private lazy var session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)

    /// Ephemeral: no cookie, no cache, nothing of the exchange on the phone.
    init(url: URL, key: String, configuration: URLSessionConfiguration = .ephemeral) {
        self.url = url
        self.key = key
        self.configuration = configuration
        configuration.timeoutIntervalForResource = 30
    }

    func send(payload: String, onAnswer: @escaping (KotlinInt?) -> Void) {
        session.dataTask(with: request(for: payload)) { _, response, _ in
            onAnswer((response as? HTTPURLResponse).map { KotlinInt(value: Int32($0.statusCode)) })
        }.resume()
    }

    func request(for payload: String) -> URLRequest {
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.httpBody = Data(payload.utf8)
        request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.setValue(key, forHTTPHeaderField: ReportSinkKt.APP_KEY_HEADER)
        // iOS would put its own version in the first, and the player's languages in the second.
        request.setValue("RandomPic", forHTTPHeaderField: "User-Agent")
        request.setValue("*", forHTTPHeaderField: "Accept-Language")
        return request
    }

    /// The report goes to the relay or nowhere: never where a Wi-Fi sign-in page points.
    func urlSession(
        _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
