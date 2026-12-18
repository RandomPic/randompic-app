import UIKit
import XCTest

/// The screenshots of the App Store listing (issue #54): the app's own screens on an iPhone with a
/// 6.9-inch display, 1320 x 2868 pixels, the size the listing asks for (App Store Connect scales them
/// down for smaller iPhones). One set per language of the listing, kept in
/// `store/app-store/screenshots/<language>/` and compared like the other screenshots. Debug builds
/// draw each screen from fixed data (`--store-screen`, Debug/StoreScreens.swift), the same as the
/// Google Play screenshots.
///
/// `scripts/test-ios.sh` runs them with the other UI tests, on the iPhone Pro Max simulator it picks
/// and whose status bar it sets (9:41, full battery); on a smaller iPhone they fail. A missing or different screenshot fails and is printed in the log in base64,
/// between `BEGIN-IOS-SCREENSHOT store_<language>_<name>` and `END-IOS-SCREENSHOT`: read it, then add
/// it to the folder.
final class StoreScreenshotTests: XCTestCase {

    /// The listing's languages: its folder, and the app's language and region.
    private static let languages = [("fr-FR", "fr", "fr_FR"), ("en-US", "en", "en_US")]
    private static let screens = ["1-round", "2-reveal", "3-lobby", "4-scores", "5-filters"]
    private static let pixels = (width: 1320, height: 2868)

    private static let repository = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    func testTheAppStoreScreenshots() throws {
        let photo = try Data(contentsOf: Self.repository.appendingPathComponent("store/photos/round.jpg"))
        var problems: [String] = []
        for (folder, language, region) in Self.languages {
            for screen in Self.screens {
                let app = XCUIApplication()
                app.launchArguments = ["--store-screen", screen, "-AppleLanguages", "(\(language))", "-AppleLocale", region]
                app.launchEnvironment["RANDOMPIC_STORE_PHOTO"] = photo.base64EncodedString()
                app.launch()
                XCTAssertTrue(app.wait(for: .runningForeground, timeout: 30), "\(screen) in \(folder): the app started")
                dismissTheSystemBanner()
                waitUntilTheScreenIsStill()
                let png = try opaquePNG(XCUIScreen.main.screenshot().pngRepresentation)
                problems += check("\(folder)/\(screen)", png)
                app.terminate()
            }
        }
        XCTAssertTrue(problems.isEmpty, problems.joined(separator: "\n"))
    }

    /// What is wrong with this screenshot, compared with its reference: nothing, or one line.
    private func check(_ name: String, _ png: Data) -> [String] {
        guard let shot = UIImage(data: png)?.cgImage else { return ["\(name): the screenshot could not be read"] }
        if shot.width != Self.pixels.width || shot.height != Self.pixels.height {
            return ["\(name): \(shot.width) x \(shot.height) pixels, not \(Self.pixels.width) x \(Self.pixels.height): run on an iPhone Pro Max simulator"]
        }
        let path = Self.repository.appendingPathComponent("store/app-store/screenshots/\(name).png")
        guard let reference = UIImage(contentsOfFile: path.path)?.cgImage else {
            report(name, png)
            return ["\(name): no reference in store/app-store/screenshots; the screenshot is in the log"]
        }
        // The App Store refuses an image with an alpha channel.
        let opaque: [CGImageAlphaInfo] = [.none, .noneSkipFirst, .noneSkipLast]
        if !opaque.contains(reference.alphaInfo) {
            return ["\(name): the reference has an alpha channel, which the App Store refuses"]
        }
        let difference = Self.differingPixels(shot, reference)
        if difference > 0.002 {
            report(name, png)
            return ["\(name) differs from its reference on \(Int(difference * 1000)) ‰ of its pixels; the screenshot is in the log"]
        }
        return []
    }

    /// The screenshot without an alpha channel, in 8-bit sRGB, at its size in pixels.
    private func opaquePNG(_ png: Data) throws -> Data {
        let cgImage = try XCTUnwrap(UIImage(data: png)?.cgImage, "the simulator's screenshot could not be read")
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        format.preferredRange = .standard
        let size = CGSize(width: cgImage.width, height: cgImage.height)
        return UIGraphicsImageRenderer(size: size, format: format).pngData { _ in
            UIImage(cgImage: cgImage).draw(in: CGRect(origin: .zero, size: size))
        }
    }

    private func report(_ name: String, _ png: Data) {
        let encoded = png.base64EncodedString()
        print("BEGIN-IOS-SCREENSHOT store_\(name.replacingOccurrences(of: "/", with: "_"))")
        var start = encoded.startIndex
        while start < encoded.endIndex {
            let end = encoded.index(start, offsetBy: 4_000, limitedBy: encoded.endIndex) ?? encoded.endIndex
            print(encoded[start..<end])
            start = end
        }
        print("END-IOS-SCREENSHOT")
    }

    /// The share of pixels that differ noticeably, or 1 when the sizes differ.
    private static func differingPixels(_ a: CGImage, _ b: CGImage) -> Double {
        guard let left = rgba(a), let right = rgba(b), left.count == right.count else { return 1 }
        var differing = 0
        for index in stride(from: 0, to: left.count, by: 4) {
            let delta = (0..<3).map { abs(Int(left[index + $0]) - Int(right[index + $0])) }.max() ?? 0
            if delta > 16 { differing += 1 }
        }
        return Double(differing) / Double(left.count / 4)
    }

    private static func rgba(_ cgImage: CGImage) -> [UInt8]? {
        let width = cgImage.width, height = cgImage.height
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            ) else { return false }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        return drawn ? pixels : nil
    }

    // MARK: - The simulator's own screen

    /// A notification of the system (such as Apple Intelligence on a new simulator) swiped away.
    private func dismissTheSystemBanner() {
        let banner = springboard.descendants(matching: .any).matching(identifier: "NotificationShortLookView").firstMatch
        guard banner.waitForExistence(timeout: 2) else { return }
        print("SYSTEM BANNER \"\(banner.label)\": swiped away")
        if banner.isHittable { banner.swipeUp() }
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: banner)
        if XCTWaiter().wait(for: [gone], timeout: 15) != .completed { print("The system banner was still there after 15 s.") }
    }

    /// Waits until two screenshots in a row are the same: the photo drawn, the animations over.
    private func waitUntilTheScreenIsStill(timeout: TimeInterval = 10) {
        var last = XCUIScreen.main.screenshot().pngRepresentation
        var same = 0
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            _ = XCTWaiter().wait(for: [XCTestExpectation(description: "a moment")], timeout: 0.5)
            let now = XCUIScreen.main.screenshot().pngRepresentation
            same = now == last ? same + 1 : 0
            if same == 2 { return }
            last = now
        }
        print("The screen was still moving after \(Int(timeout)) s.")
    }
}
