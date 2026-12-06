import AppKit
import CoreText
import Foundation

/// Reads "fontPath<TAB>index<TAB>size<TAB>text<TAB>outPath" and writes a white PNG
/// with the text shaped by Core Text. Replies OK or ERR.

func render(fontPath: String, index: Int, size: CGFloat, text: String, outPath: String) throws {
    let url = URL(fileURLWithPath: fontPath) as CFURL
    CTFontManagerRegisterFontsForURL(url, .process, nil)
    guard let descriptors = CTFontManagerCreateFontDescriptorsFromURL(url) as? [CTFontDescriptor] else {
        throw NSError(domain: "glyph", code: 1)
    }
    if index < 0 || index >= descriptors.count {
        throw NSError(domain: "glyph", code: 2)
    }
    let font = CTFontCreateWithFontDescriptor(descriptors[index], size, nil) as NSFont
    let textFont = NSFont(descriptor: font.fontDescriptor, size: size) ?? font
    let attributed = NSAttributedString(
        string: text,
        attributes: [
            .font: textFont,
            .foregroundColor: NSColor.black,
        ]
    )
    let bounds = attributed.boundingRect(
        with: NSSize(width: 2000, height: 2000),
        options: [.usesLineFragmentOrigin, .usesFontLeading]
    )
    let pad: CGFloat = 16
    let width = max(8, Int(ceil(bounds.width + pad * 2)))
    let height = max(8, Int(ceil(bounds.height + pad * 2)))
    guard let context = CGContext(
        data: nil,
        width: width,
        height: height,
        bitsPerComponent: 8,
        bytesPerRow: 0,
        space: CGColorSpaceCreateDeviceRGB(),
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
    ) else {
        throw NSError(domain: "glyph", code: 3)
    }
    context.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
    context.fill(CGRect(x: 0, y: 0, width: width, height: height))
    NSGraphicsContext.saveGraphicsState()
    let graphics = NSGraphicsContext(cgContext: context, flipped: false)
    NSGraphicsContext.current = graphics
    let point = NSPoint(x: pad - bounds.origin.x, y: pad - bounds.origin.y)
    attributed.draw(at: point)
    NSGraphicsContext.restoreGraphicsState()
    guard let image = context.makeImage(),
          let png = NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:])
    else {
        throw NSError(domain: "glyph", code: 4)
    }
    try png.write(to: URL(fileURLWithPath: outPath))
}

while let line = readLine(strippingNewline: true) {
    if line == "QUIT" {
        print("OK")
        fflush(stdout)
        break
    }
    let parts = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
    if parts.count != 5 {
        print("ERR")
        fflush(stdout)
        continue
    }
    do {
        try render(
            fontPath: parts[0],
            index: Int(parts[1]) ?? 0,
            size: CGFloat(Double(parts[2]) ?? 180),
            text: parts[3],
            outPath: parts[4]
        )
        print("OK")
    } catch {
        fputs("\(error)\n", stderr)
        print("ERR")
    }
    fflush(stdout)
}
