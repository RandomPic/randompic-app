import Foundation
import Shared

// Bytes between Swift and the shared Kotlin code, which sees them as `KotlinByteArray`.

extension Data {
    func kotlinByteArray() -> KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (index, byte) in enumerated() {
            array.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return array
    }
}

extension KotlinByteArray {
    func data() -> Data {
        Data((0..<size).map { UInt8(bitPattern: get(index: $0)) })
    }
}
