import ImageIO
import Photos
import UIKit

/// The photos of the review (decision D1, issue #207), decoded small for the grid or large for a
/// long press: from the library with PhotoKit, or from the picker's copies in the caches. Kept in
/// memory only, and only the small ones: nothing is written anywhere, nothing leaves the phone.
enum PhotoThumbnails {
    /// The side a photo of the grid is decoded at, in pixels: three photos a row on a phone, at 3x.
    static let gridSide = 400
    /// The longest side a photo shown large is decoded at: enough for a phone screen.
    static let largeSide = 2048

    private static let cache: NSCache<NSString, UIImage> = {
        let cache = NSCache<NSString, UIImage>()
        // A review holds 50 photos by default, 300 at most per session (spec §4).
        cache.countLimit = 300
        return cache
    }()

    /// The photo at `uri`, at least `side` pixels on its shortest side for the grid (`fill`), or at
    /// most `side` on its longest side once shown large. Nil when it cannot be read on this phone,
    /// such as a photo kept only in iCloud: the review never downloads, as the import never does.
    static func image(_ uri: String, side: Int, fill: Bool = true) async -> UIImage? {
        let key = "\(side)|\(uri)" as NSString
        if let cached = cache.object(forKey: key) { return cached }
        let image: UIImage?
        if let localIdentifier = LibraryPhotoURI.localIdentifier(of: uri) {
            image = await libraryImage(localIdentifier: localIdentifier, side: side, fill: fill)
        } else {
            image = await Task.detached(priority: .userInitiated) { decodeFile(uri, side: side, fill: fill) }.value
        }
        if let image, side <= gridSide { cache.setObject(image, forKey: key) }
        return image
    }

    /// A copy of the picker's, or a test's drawn photo: decoded at once, never at full size.
    static func decodeFile(_ uri: String, side: Int, fill: Bool = true) -> UIImage? {
        guard let url = URL(string: uri), url.isFileURL,
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        // For the grid, the shortest side must reach `side`: the longest one is asked a third more,
        // enough for photos up to 4:3. Wider ones come out a little softer in their square.
        let longest = fill ? side * 4 / 3 : side
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: longest,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary).map { UIImage(cgImage: $0) }
    }

    private static func libraryImage(localIdentifier: String, side: Int, fill: Bool) async -> UIImage? {
        guard let asset = PHAsset.fetchAssets(withLocalIdentifiers: [localIdentifier], options: nil).firstObject else {
            return nil
        }
        let options = PHImageRequestOptions()
        // One answer only, at the size asked for, rather than a blurry one first.
        options.deliveryMode = .highQualityFormat
        options.resizeMode = .fast
        options.isNetworkAccessAllowed = false
        let size = CGSize(width: side, height: side)
        return await withCheckedContinuation { continuation in
            PHImageManager.default().requestImage(
                for: asset, targetSize: size, contentMode: fill ? .aspectFill : .aspectFit, options: options
            ) { image, _ in
                continuation.resume(returning: image)
            }
        }
    }
}
