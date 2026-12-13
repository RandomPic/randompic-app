import CoreGraphics
import Foundation
import ImageIO
import Photos
import Shared
import UIKit
import Vision

/// Finds documents and screens among the player's photos with Apple's Vision classifier, on this
/// iPhone (decision D1, issue #49). Nothing leaves the phone: Vision runs on the device, and each
/// photo is read as a small thumbnail, one at a time, never from iCloud. The shared code maps
/// Vision's labels to the categories, as Android's model does with its own.
final class VisionPhotoClassifier: NSObject, SwiftPhotoClassifier {
    /// Vision looks at a few hundred pixels: a larger thumbnail only costs time and battery.
    static let thumbnailSide: CGFloat = 360

    private let queue = DispatchQueue(label: "com.randompic.vision", qos: .utility)

    func classify(uri: String, labels: Set<String>, onClassified: @escaping ([String: KotlinFloat]?) -> Void) {
        queue.async {
            let confidences = Self.thumbnail(of: uri).flatMap { Self.confidences(in: $0.image, orientation: $0.orientation, labels: labels) }
            onClassified(confidences?.mapValues { KotlinFloat(value: $0) })
        }
    }

    /// The request the app runs: its revision pinned, so that an iOS update does not change what
    /// is found without the stored analyses knowing.
    static func request() -> VNClassifyImageRequest {
        let request = VNClassifyImageRequest()
        request.revision = VNClassifyImageRequestRevision1
        return request
    }

    /// Vision's confidence for each of `labels` that it finds in `image`, or nil when it fails.
    static func confidences(in image: CGImage, orientation: CGImagePropertyOrientation, labels: Set<String>) -> [String: Float]? {
        let request = request()
        do {
            try VNImageRequestHandler(cgImage: image, orientation: orientation, options: [:]).perform([request])
        } catch {
            return nil
        }
        var found: [String: Float] = [:]
        for observation in request.results ?? [] where labels.contains(observation.identifier) {
            found[observation.identifier] = observation.confidence
        }
        return found
    }

    /// A small copy of the photo at `uri`, a library photo or a file, and which way is up.
    static func thumbnail(of uri: String) -> (image: CGImage, orientation: CGImagePropertyOrientation)? {
        if let localIdentifier = LibraryPhotoURI.localIdentifier(of: uri) {
            return libraryThumbnail(localIdentifier: localIdentifier)
        }
        guard let url = URL(string: uri), url.isFileURL, let source = CGImageSourceCreateWithURL(url as CFURL, nil) else {
            return nil
        }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: thumbnailSide,
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return (image, .up)
    }

    private static func libraryThumbnail(localIdentifier: String) -> (image: CGImage, orientation: CGImagePropertyOrientation)? {
        guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [localIdentifier], options: nil).firstObject else {
            return nil
        }
        let options = PHImageRequestOptions()
        options.isSynchronous = true
        options.deliveryMode = .highQualityFormat
        options.resizeMode = .fast
        // A photo kept only in iCloud is not downloaded: nothing goes on the internet.
        options.isNetworkAccessAllowed = false
        var thumbnail: UIImage?
        PHImageManager.default().requestImage(
            for: asset,
            targetSize: CGSize(width: thumbnailSide, height: thumbnailSide),
            contentMode: .aspectFit,
            options: options
        ) { image, _ in thumbnail = image }
        guard let thumbnail, let image = thumbnail.cgImage else { return nil }
        return (image, CGImagePropertyOrientation(thumbnail.imageOrientation))
    }
}

extension CGImagePropertyOrientation {
    /// The same turn as UIKit's.
    init(_ orientation: UIImage.Orientation) {
        switch orientation {
        case .up: self = .up
        case .upMirrored: self = .upMirrored
        case .down: self = .down
        case .downMirrored: self = .downMirrored
        case .left: self = .left
        case .leftMirrored: self = .leftMirrored
        case .right: self = .right
        case .rightMirrored: self = .rightMirrored
        @unknown default: self = .up
        }
    }
}
