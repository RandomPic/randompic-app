import Foundation
import Photos
import Shared

/// The address of a photo of the library, as the import passes it to the preparer: the asset's
/// local identifier, never a file path. It stays on this phone, like every `PhotoInfo`.
enum LibraryPhotoURI {
    static let prefix = "photos-asset:"

    static func of(localIdentifier: String) -> String {
        prefix + (localIdentifier.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? localIdentifier)
    }

    static func localIdentifier(of uri: String) -> String? {
        guard uri.hasPrefix(prefix) else { return nil }
        return String(uri.dropFirst(prefix.count)).removingPercentEncoding
    }
}

/// How the import goes, from what the player shares of the library (decision D1).
enum ImportRoute: Equatable {
    /// The library, wholly or partly shared: photos drawn at random.
    case library(MediaAccess)
    /// Never asked: explain why before the system asks.
    case explain
    /// Refused or restricted: the system picker, which needs no access.
    case picker

    init(_ status: PHAuthorizationStatus) {
        switch status {
        case .authorized: self = .library(.full)
        case .limited: self = .library(.limited)
        case .notDetermined: self = .explain
        default: self = .picker
        }
    }

    /// True when the player shares the library, wholly or partly.
    var sharesLibrary: Bool {
        if case .library = self { return true }
        return false
    }

    /// True when a tap on the import button first lets the player change which photos they share:
    /// only some are, and the system no longer offers it by itself (Info.plist). On Android 14+,
    /// each tap asks again for the same reason.
    var offersToChangeSharedPhotos: Bool {
        self == .library(.limited)
    }
}

/// Runs its action the first time it is called, and never again: the system may answer the
/// picker of the shared photos twice.
final class CallOnce {
    private let lock = NSLock()
    private var action: (() -> Void)?

    init(_ action: @escaping () -> Void) {
        self.action = action
    }

    func callAsFunction() {
        lock.lock()
        let action = self.action
        self.action = nil
        lock.unlock()
        action?()
    }
}

/// The photos of the library the player shares, read with PhotoKit (decision D1). Lists dates,
/// albums and system marks only: no pixel, and nothing of it leaves the phone.
final class PhotoLibrarySource: NSObject, SwiftMediaSource {
    let access: MediaAccess

    init(access: MediaAccess) {
        self.access = access
    }

    func listPhotos(onListed: @escaping ([PhotoInfo]) -> Void) {
        DispatchQueue.global(qos: .userInitiated).async {
            onListed(Self.photos())
        }
    }

    private static func photos() -> [PhotoInfo] {
        let albums = albumOfEachPhoto()
        let selfies = identifiers(in: .smartAlbumSelfPortraits)
        var photos: [PhotoInfo] = []
        PHAsset.fetchAssets(with: .image, options: nil).enumerateObjects { asset, _, _ in
            let id = asset.localIdentifier
            photos.append(photoInfo(
                localIdentifier: id,
                createdAt: asset.creationDate,
                modifiedAt: asset.modificationDate,
                album: albums[id],
                isScreenshot: asset.mediaSubtypes.contains(.photoScreenshot),
                isSelfie: selfies.contains(id)
            ))
        }
        return photos
    }

    /// The album of each photo the player filed in one: the first by name when there are several,
    /// so that the same photo always counts in the same album.
    private static func albumOfEachPhoto() -> [String: String] {
        var albums: [String: String] = [:]
        PHAssetCollection.fetchAssetCollections(with: .album, subtype: .albumRegular, options: nil)
            .enumerateObjects { album, _, _ in
                guard let name = album.localizedTitle else { return }
                PHAsset.fetchAssets(in: album, options: nil).enumerateObjects { asset, _, _ in
                    let id = asset.localIdentifier
                    if let current = albums[id], current <= name { return }
                    albums[id] = name
                }
            }
        return albums
    }

    private static func identifiers(in smartAlbum: PHAssetCollectionSubtype) -> Set<String> {
        var ids = Set<String>()
        PHAssetCollection.fetchAssetCollections(with: .smartAlbum, subtype: smartAlbum, options: nil)
            .enumerateObjects { album, _, _ in
                PHAsset.fetchAssets(in: album, options: nil).enumerateObjects { asset, _, _ in ids.insert(asset.localIdentifier) }
            }
        return ids
    }
}

/// What the shared filters read of one photo of the library.
func photoInfo(
    localIdentifier: String, createdAt: Date?, modifiedAt: Date?, album: String?, isScreenshot: Bool, isSelfie: Bool
) -> PhotoInfo {
    let taken = createdAt.map { Int64($0.timeIntervalSince1970 * 1000) }
    return PhotoInfo(
        id: localIdentifier,
        uri: LibraryPhotoURI.of(localIdentifier: localIdentifier),
        takenAtMs: taken.map { KotlinLong(value: $0) },
        // A photo never edited is as old as it was taken.
        modifiedAtMs: modifiedAt.map { Int64($0.timeIntervalSince1970 * 1000) } ?? taken ?? 0,
        album: album,
        isScreenshot: isScreenshot,
        isSelfie: isSelfie
    )
}
