import Foundation
import ImageIO
import Photos
import Shared
import UniformTypeIdentifiers

/// Turns a photo the player brings into the copy the game sends (audit S5), as on Android: a new
/// JPEG of at most `PREPARED_PHOTO_MAX_SIDE` pixels on its longest side, turned upright, and
/// without any metadata (no GPS, camera, date). Only the prepared copy leaves the phone.
///
/// Reads library photos (`photos-asset:`) that are on the phone only: a photo kept in iCloud
/// alone is left out rather than downloaded, so the import never goes on the internet. Reads
/// picked photos (`file:`) and deletes their temporary copy once prepared.
final class PhotoPreparer: NSObject, SwiftPhotoPreparer {
    private let directory: URL
    private let queue = DispatchQueue(label: "com.randompic.photo-preparer", qos: .userInitiated)

    /// Prepared copies and picked photos, in the app's caches; both go with the session.
    init(directory: URL) {
        self.directory = directory
    }

    static var appDirectory: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("prepared-photos", isDirectory: true)
    }

    /// Where the picker's photos are copied until they are prepared.
    var pickedDirectory: URL { directory.appendingPathComponent("picked", isDirectory: true) }

    func prepare(sourceUri: String, onPrepared: @escaping (String?) -> Void) {
        queue.async { onPrepared(self.prepareNow(sourceUri)) }
    }

    func clear() {
        try? FileManager.default.removeItem(at: directory)
    }

    func prepareNow(_ sourceUri: String) -> String? {
        guard let data = read(sourceUri) else { return nil }
        if let picked = URL(string: sourceUri), picked.isFileURL, picked.path.hasPrefix(pickedDirectory.path) {
            try? FileManager.default.removeItem(at: picked)
        }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            // The camera's orientation goes into the pixels: the copy carries no orientation tag.
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: Int(IosMediaKt.PREPARED_PHOTO_MAX_SIDE),
        ]
        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appendingPathComponent(UUID().uuidString + ".jpg")
        guard let destination = CGImageDestinationCreateWithURL(url as CFURL, UTType.jpeg.identifier as CFString, 1, nil) else {
            return nil
        }
        // Only the quality is given: none of the original's properties is copied.
        let properties: [CFString: Any] = [kCGImageDestinationLossyCompressionQuality: IosMediaKt.PREPARED_PHOTO_QUALITY]
        CGImageDestinationAddImage(destination, image, properties as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            try? FileManager.default.removeItem(at: url)
            return nil
        }
        return url.absoluteString
    }

    private func read(_ uri: String) -> Data? {
        if let id = LibraryPhotoURI.localIdentifier(of: uri) {
            return Self.libraryData(localIdentifier: id)
        }
        guard let url = URL(string: uri), url.isFileURL else { return nil }
        return try? Data(contentsOf: url)
    }

    private static func libraryData(localIdentifier: String) -> Data? {
        guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [localIdentifier], options: nil).firstObject else { return nil }
        let options = PHImageRequestOptions()
        options.isSynchronous = true
        options.deliveryMode = .highQualityFormat
        options.version = .current
        options.isNetworkAccessAllowed = false
        var data: Data?
        PHImageManager.default().requestImageDataAndOrientation(for: asset, options: options) { found, _, _, _ in
            data = found
        }
        return data
    }
}
