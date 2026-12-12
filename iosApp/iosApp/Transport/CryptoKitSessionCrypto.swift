import CryptoKit
import Foundation
import Shared

/// The cryptography of the TCP transport on iOS (issue #44): CryptoKit's P-384 ECDH, SHA-256,
/// HKDF-SHA-256 and AES-256-GCM, the same suite as `JdkSessionCrypto` on Android. The handshake
/// that chains them is the shared `SecureLink`.
///
/// Some argument labels end with `_`: Kotlin/Native gives them that name in the `SwiftCrypto`
/// protocol it generates, and Swift requires the same labels.
final class CryptoKitSessionCrypto: NSObject, SwiftCrypto {

    func generateKeyPair() -> SwiftKeyPair {
        P384KeyPair()
    }

    func sha256(data_ data: Data) -> Data {
        Data(SHA256.hash(data: data))
    }

    func hkdf(secret: Data, salt: Data, info: Data, length_ length: Int32) -> Data {
        HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: secret),
            salt: salt,
            info: info,
            outputByteCount: Int(length)
        ).withUnsafeBytes { Data($0) }
    }

    /// The ciphertext followed by its 16-byte tag. The shared code always gives a 32-byte key and
    /// a 12-byte nonce.
    func seal(key: Data, nonce: Data, plaintext_ plaintext: Data) -> Data {
        do {
            let box = try AES.GCM.seal(plaintext, using: SymmetricKey(data: key), nonce: AES.GCM.Nonce(data: nonce))
            // A fresh Data: `box.ciphertext` is a slice whose indices do not start at 0.
            var sealed = Data(box.ciphertext)
            sealed.append(box.tag)
            return sealed
        } catch {
            preconditionFailure("AES-GCM refused a \(key.count)-byte key or a \(nonce.count)-byte nonce: \(error)")
        }
    }

    func unseal(key: Data, nonce: Data, sealed: Data) -> Data? {
        guard sealed.count >= 16, let nonce = try? AES.GCM.Nonce(data: nonce) else { return nil }
        guard let box = try? AES.GCM.SealedBox(nonce: nonce, ciphertext: sealed.dropLast(16), tag: sealed.suffix(16)) else {
            return nil
        }
        return try? AES.GCM.open(box, using: SymmetricKey(data: key))
    }
}

/// One handshake's key pair. The private key never leaves CryptoKit.
final class P384KeyPair: NSObject, SwiftKeyPair {
    private let key = P384.KeyAgreement.PrivateKey()

    var publicKey: Data {
        key.publicKey.x963Representation
    }

    func agree(peerPublicKey: Data) -> Data? {
        guard let peer = try? P384.KeyAgreement.PublicKey(x963Representation: peerPublicKey),
              let secret = try? key.sharedSecretFromKeyAgreement(with: peer) else {
            return nil
        }
        return secret.withUnsafeBytes { Data($0) }
    }
}
