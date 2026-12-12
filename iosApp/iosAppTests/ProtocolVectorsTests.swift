import Shared
import XCTest

/// Replays every protocol vector of `protocol/vectors/` through the `shared/` framework, as the
/// JVM, Android and on-device Android tests do (issue #42): each vector decodes, and encodes back
/// to the same bytes; each rejected vector is refused. The vectors are copied into the test bundle.
final class ProtocolVectorsTests: XCTestCase {

    func testEveryVectorDecodesAndEncodesBackByteForByte() throws {
        let files = try vectorFiles(in: "vectors")
        XCTAssertFalse(files.isEmpty, "no vector in the test bundle")
        for file in files {
            let wire = try wireBytes(of: file)
            let message = try XCTUnwrap(
                ProtocolCodec.shared.decode(bytes: wire.kotlinByteArray()),
                "\(file.lastPathComponent) decodes"
            )
            let encoded = ProtocolCodec.shared.encode(message: message).data()
            XCTAssertEqual(encoded, wire, "\(file.lastPathComponent) encodes back to the same bytes")
        }
    }

    func testEveryRejectedVectorIsRefused() throws {
        let files = try vectorFiles(in: "vectors/rejected")
        XCTAssertFalse(files.isEmpty, "no rejected vector in the test bundle")
        for file in files {
            let wire = try wireBytes(of: file)
            XCTAssertNil(
                ProtocolCodec.shared.decode(bytes: wire.kotlinByteArray()),
                "\(file.lastPathComponent) is refused"
            )
        }
    }

    func testTheAppShowsTheBetaModes() {
        XCTAssertEqual(GameModePresets.shared.beta.map(\.name), ["Casual", "Competitive", "Champion"])
    }

    private func vectorFiles(in directory: String) throws -> [URL] {
        let bundle = Bundle(for: ProtocolVectorsTests.self)
        let url = try XCTUnwrap(bundle.resourceURL?.appendingPathComponent(directory, isDirectory: true))
        return try FileManager.default.contentsOfDirectory(at: url, includingPropertiesForKeys: nil)
            .filter { $0.pathExtension == "json" }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    private func wireBytes(of file: URL) throws -> Data {
        let json = try JSONSerialization.jsonObject(with: Data(contentsOf: file))
        let vector = try XCTUnwrap(json as? [String: Any], file.lastPathComponent)
        let base64 = try XCTUnwrap(vector["wireBase64"] as? String, "\(file.lastPathComponent) has wireBase64")
        return try XCTUnwrap(Data(base64Encoded: base64), "\(file.lastPathComponent) has valid base64")
    }
}

private extension Data {
    func kotlinByteArray() -> KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (index, byte) in enumerated() {
            array.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return array
    }
}

private extension KotlinByteArray {
    func data() -> Data {
        Data((0..<size).map { UInt8(bitPattern: get(index: $0)) })
    }
}
