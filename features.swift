import Foundation
import Vision

// Apple's local Vision feature prints. Extract only from the snapshot's verified images.
let directory = URL(fileURLWithPath: CommandLine.arguments[1])
for file in try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil) where file.pathExtension == "jpg" {
    let request = VNGenerateImageFeaturePrintRequest()
    request.revision = VNGenerateImageFeaturePrintRequestRevision1
    try VNImageRequestHandler(url: file).perform([request])
    guard let feature = request.results?.first as? VNFeaturePrintObservation, feature.elementType == .float else { continue }
    let vector = feature.data.withUnsafeBytes { Array($0.bindMemory(to: Float.self)) }
    let data = try JSONSerialization.data(withJSONObject: ["id": file.deletingPathExtension().lastPathComponent, "vector": vector])
    print(String(decoding: data, as: UTF8.self))
}
