// What Apple's Vision classifier answers for each photo of a folder (issue #228), as JSON.
//
//   swift scripts/vision-report.swift testdata/photos > testdata/vision/mac-answers.json
//
// Runs on a Mac, with the same request, revision and thumbnail size as the iOS app
// (VisionPhotoClassifier.swift). Not in the iOS simulator: there, Vision answers without an error,
// but its confidences have nothing to do with the photo. Labels under 0.05 are left out.
import CoreGraphics
import Foundation
import ImageIO
import Vision

let folder = URL(fileURLWithPath: CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "testdata/photos")
let thumbnailSide = 360

func thumbnail(of url: URL) -> CGImage? {
    guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
    let options: [CFString: Any] = [
        kCGImageSourceCreateThumbnailFromImageAlways: true,
        kCGImageSourceCreateThumbnailWithTransform: true,
        kCGImageSourceThumbnailMaxPixelSize: thumbnailSide,
    ]
    return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
}

let files = try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)
    .filter { ["jpg", "jpeg", "png", "heic"].contains($0.pathExtension.lowercased()) }
    .sorted { $0.lastPathComponent < $1.lastPathComponent }
var lines: [String] = []
for file in files {
    guard let image = thumbnail(of: file) else { fatalError("unreadable: \(file.lastPathComponent)") }
    let request = VNClassifyImageRequest()
    request.revision = VNClassifyImageRequestRevision1
    try VNImageRequestHandler(cgImage: image, orientation: .up, options: [:]).perform([request])
    let found = (request.results ?? []).filter { $0.confidence >= 0.05 }
        .sorted { ($1.confidence, $0.identifier) < ($0.confidence, $1.identifier) }
        .map { "\"\($0.identifier)\": \(String(format: "%.3f", $0.confidence))" }
    lines.append("    \"\(file.lastPathComponent)\": {\(found.joined(separator: ", "))}")
}
let system = ProcessInfo.processInfo.operatingSystemVersionString
print("""
{
  "description": "What Vision answers for each test photo. Written by scripts/vision-report.swift, not by hand.",
  "system": "macOS \(system)",
  "revision": \(VNClassifyImageRequestRevision1),
  "thumbnailSide": \(thumbnailSide),
  "photos": {
\(lines.joined(separator: ",\n"))
  }
}
""")
