import Shared
import XCTest

/// The open source licenses screen (issue #142): its data as the build writes it, read from Swift,
/// and the way it shows a text.
final class LicensesTests: XCTestCase {

    func testEveryLibraryTheBuildListsHasTheTextOfEachOfItsLicenses() throws {
        // What `:shared:writeIosLicenses` wrote for this build of the app, in the repository on the
        // Mac that runs this simulator.
        let directory = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("shared/build/licenses/ios")
        let notices = try XCTUnwrap(ShippedNotices.read(from: directory), "no data in \(directory.path)")

        let ids = Set(notices.libraries.map(\.id))
        for expected in ["org.jetbrains.kotlin:kotlin-stdlib", "org.jetbrains.kotlinx:kotlinx-coroutines-core", "nearby", "boringssl-swiftpm"] {
            XCTAssertTrue(ids.contains(expected), "\(expected) is not listed")
        }
        for library in notices.libraries {
            XCTAssertFalse(library.licenses.isEmpty, "\(library.id) has no license")
            for license in library.licenses {
                let text = ShippedNotices.licenseText(license.id, in: directory) ?? ""
                XCTAssertFalse(text.isEmpty, "\(library.id): no text for \(license.id)")
            }
        }
        XCTAssertTrue(notices.embedded.contains { $0.name == "Protocol Buffers" && $0.text.contains("Redistribution") })
    }

    func testTheDataIsReadFromItsFiles() throws {
        let directory = try LicenseFixtures.directory()
        let notices = try XCTUnwrap(ShippedNotices.read(from: directory))

        XCTAssertEqual(notices.libraries.map(\.name), ["BoringSSL", "kotlin-stdlib", "kotlinx-coroutines-core", "Nearby Connections"])
        XCTAssertEqual(notices.libraries[0].licenses.map(\.name), ["OpenSSL, SSLeay, ISC and MIT licenses"])
        XCTAssertEqual(notices.embedded.map(\.name), ["MurmurHash3", "Protocol Buffers"])
        XCTAssertEqual(notices.embedded[1].libraries, ["nearby"])
        XCTAssertEqual(ShippedNotices.licenseText("Apache-2.0", in: directory), LicenseFixtures.apache)
        XCTAssertNil(ShippedNotices.licenseText("BoringSSL", in: directory), "a license the app does not carry")
    }

    func testDataThatCannotBeReadGivesNothingInsteadOfACrash() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("licenses-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try "{\"libraries\": 3}".write(to: directory.appendingPathComponent("libraries.json"), atomically: true, encoding: .utf8)
        try "{}".write(to: directory.appendingPathComponent("notices.json"), atomically: true, encoding: .utf8)

        XCTAssertNil(ShippedNotices.read(from: directory))
        XCTAssertNil(ShippedNotices.read(from: nil))
    }

    func testALibraryShowsItsVersionAndLicenses() throws {
        let notices = try LicenseFixtures.notices()
        let coroutines = try XCTUnwrap(notices.libraries.first { $0.name == "kotlinx-coroutines-core" })
        XCTAssertEqual(LicensesView.detail(of: coroutines), "1.11.0 · Apache License 2.0")
    }

    func testATextIsCutIntoParagraphsEachOnOneLine() {
        let text = "Apache License\n   Version 2.0, January 2004\n\n\n  1. Definitions.\r\n\n \"License\" shall mean\n  the terms.\n"
        XCTAssertEqual(
            LicensesView.paragraphs(text),
            ["Apache License Version 2.0, January 2004", "1. Definitions.", "\"License\" shall mean the terms."]
        )
        XCTAssertEqual(LicensesView.paragraphs(" \n\n "), [])
    }
}

/// A small list of licenses, the same on every run, for the tests and the screenshots.
enum LicenseFixtures {
    static let apache = """
        Apache License
        Version 2.0, January 2004
        http://www.apache.org/licenses/

        TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

        1. Definitions.

        "License" shall mean the terms and conditions for use, reproduction,
        and distribution as defined by Sections 1 through 9 of this document.
        """

    static let libraries = """
        {"libraries": [
          {"uniqueId": "org.jetbrains.kotlinx:kotlinx-coroutines-core", "artifactVersion": "1.11.0",
           "name": "kotlinx-coroutines-core", "licenses": ["Apache-2.0"]},
          {"uniqueId": "nearby", "artifactVersion": "ab274ae", "name": "Nearby Connections", "licenses": ["Apache-2.0"]},
          {"uniqueId": "boringssl-swiftpm", "artifactVersion": "0.7.2", "name": "BoringSSL", "licenses": ["BoringSSL"]},
          {"uniqueId": "org.jetbrains.kotlin:kotlin-stdlib", "artifactVersion": "2.5.0", "name": "kotlin-stdlib",
           "licenses": ["Apache-2.0"]}
         ],
         "licenses": {
          "Apache-2.0": {"name": "Apache License 2.0", "url": "https://www.apache.org/licenses/LICENSE-2.0"},
          "BoringSSL": {"name": "OpenSSL, SSLeay, ISC and MIT licenses",
                        "url": "https://boringssl.googlesource.com/boringssl/+/HEAD/LICENSE"}
         }}
        """

    static let embedded = """
        {"notices": [
          {"name": "Protocol Buffers", "libraries": ["nearby"], "text": 0},
          {"name": "MurmurHash3", "libraries": ["nearby"], "text": 1}
         ],
         "texts": [
          "Copyright 2008 Google Inc.  All rights reserved.\\n\\nRedistribution and use in source and binary forms, with or without\\nmodification, are permitted provided that the following conditions are\\nmet:",
          "MurmurHash3 was written by Austin Appleby, and is placed in the public\\ndomain. The author hereby disclaims copyright to this source code."
         ]}
        """

    static func notices() throws -> OpenSourceNotices {
        try OpenSourceNotices.companion.parse(libraries: libraries, notices: embedded)
    }

    /// The fixture as files, as the build writes them; only Apache-2.0 has its text.
    static func directory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("licenses-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try libraries.write(to: directory.appendingPathComponent("libraries.json"), atomically: true, encoding: .utf8)
        try embedded.write(to: directory.appendingPathComponent("notices.json"), atomically: true, encoding: .utf8)
        try apache.write(to: directory.appendingPathComponent("Apache-2.0.txt"), atomically: true, encoding: .utf8)
        return directory
    }
}
