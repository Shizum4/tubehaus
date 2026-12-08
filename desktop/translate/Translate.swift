import Foundation
import NaturalLanguage
import Translation

func fail(_ code: Int32, _ msg: String) -> Never {
    FileHandle.standardError.write(Data((msg + "\n").utf8))
    exit(code)
}

guard CommandLine.arguments.count == 2 else { fail(1, "usage: translate-mac <target language>") }
let target = Locale.Language(identifier: CommandLine.arguments[1])
let text = String(decoding: FileHandle.standardInput.readDataToEndOfFile(), as: UTF8.self)
guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { fail(1, "nothing to translate") }

let recognizer = NLLanguageRecognizer()
recognizer.processString(text)
guard let found = recognizer.dominantLanguage else { fail(3, "language not recognized") }
let source = Locale.Language(identifier: found.rawValue)
if source.languageCode == target.languageCode { fail(2, "already \(found.rawValue)") }

switch await LanguageAvailability().status(from: source, to: target) {
case .installed: break
case .supported: fail(4, "\(found.rawValue) → \(CommandLine.arguments[1]) not downloaded")
default: fail(3, "\(found.rawValue) → \(CommandLine.arguments[1]) not supported")
}

do {
    let result = try await TranslationSession(installedSource: source, target: target).translate(text)
    FileHandle.standardOutput.write(Data(result.targetText.utf8))
} catch {
    fail(1, "\(error)")
}
