// Renders the demo artwork from demo_data.py with CoreGraphics: original geometric compositions in
// the Factory Records / Saville archive spirit of DESIGN.md. Output is deterministic per id and committed.
//
//   python3 ../demo_data.py > /tmp/spec.json && swift gen_art.swift /tmp/spec.json out
import AppKit
import CoreText
import Foundation

struct Item: Decodable { let id: String; let title: String; let year: Int? }
struct Spec: Decodable { let posters: [Item]; let logos: [Item] }

struct Rng {
    var s: UInt64
    init(_ seed: String) { s = seed.unicodeScalars.reduce(1469598103934665603) { ($0 ^ UInt64($1.value)) &* 1099511628211 } }
    mutating func next() -> UInt64 { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return s }
    mutating func int(_ n: Int) -> Int { Int(next() % UInt64(n)) }
    mutating func unit() -> CGFloat { CGFloat(next() % 10_000) / 10_000 }
    mutating func range(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * unit() }
}

func hex(_ v: UInt32, _ a: CGFloat = 1) -> CGColor {
    CGColor(srgbRed: CGFloat((v >> 16) & 255) / 255, green: CGFloat((v >> 8) & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: a)
}

// ground, ink, accent, second accent
let palettes: [[UInt32]] = [
    [0x0C0C0E, 0xF4F2EC, 0xE5483B, 0x3B82F6],
    [0xE9E4D8, 0x141417, 0xD4442F, 0x1F4E8C],
    [0x11202E, 0xE9E4D8, 0xF2C14E, 0x5B8A9A],
    [0x1C2B24, 0xEDE8DA, 0xD97B48, 0x8FB39A],
    [0x2A1420, 0xF1E3D3, 0xE0705A, 0x9B7BB8],
    [0xC9582F, 0x17120F, 0xF4F2EC, 0x2F5D50],
    [0x23408E, 0xF4F2EC, 0xF2C14E, 0x0C0C0E],
    [0x141417, 0xD8D4C8, 0x22C55E, 0x6F6F7A],
    [0xB9A98B, 0x1B1B1F, 0x8E2F23, 0xF4F2EC],
    [0x0E2A33, 0xF4F2EC, 0x53C3C9, 0xE5483B],
]

func context(_ w: Int, _ h: Int) -> CGContext {
    let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                      space: CGColorSpace(name: CGColorSpace.sRGB)!,
                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    c.translateBy(x: 0, y: CGFloat(h)); c.scaleBy(x: 1, y: -1) // top-left origin
    return c
}

func fill(_ c: CGContext, _ r: CGRect, _ col: CGColor) { c.setFillColor(col); c.fill(r) }
func disc(_ c: CGContext, _ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ col: CGColor) {
    c.setFillColor(col); c.fillEllipse(in: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r))
}
func ring(_ c: CGContext, _ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ w: CGFloat, _ col: CGColor) {
    c.setStrokeColor(col); c.setLineWidth(w); c.strokeEllipse(in: CGRect(x: x - r, y: y - r, width: 2 * r, height: 2 * r))
}
func poly(_ c: CGContext, _ p: [CGPoint], _ col: CGColor) {
    c.setFillColor(col); c.beginPath(); c.addLines(between: p); c.closePath(); c.fillPath()
}
func diamond(_ c: CGContext, _ x: CGFloat, _ y: CGFloat, _ r: CGFloat, _ col: CGColor) {
    poly(c, [CGPoint(x: x, y: y - r), CGPoint(x: x + r, y: y), CGPoint(x: x, y: y + r), CGPoint(x: x - r, y: y)], col)
}

/// Ten composition families drawn inside `a`.
func compose(_ c: CGContext, _ a: CGRect, _ family: Int, _ p: [UInt32], _ rng: inout Rng) {
    let ink = hex(p[1]), acc = hex(p[2]), alt = hex(p[3]), ground = hex(p[0])
    c.saveGState(); c.clip(to: a)
    let w = a.width, h = a.height, cx = a.midX, cy = a.midY, u = min(w, h)
    switch family {
    case 0: // eclipse: concentric rings around an offset disc
        let x = cx + rng.range(-0.15, 0.15) * u, y = cy + rng.range(-0.1, 0.1) * u
        for i in 0..<14 { ring(c, x, y, u * 0.16 + CGFloat(i) * u * 0.048, max(1, u * 0.004), hex(p[1], 0.75 - CGFloat(i) * 0.045)) }
        disc(c, x, y, u * 0.17, acc)
        disc(c, x + u * 0.06, y - u * 0.05, u * 0.14, ground)
    case 1: // colour-block index grid
        let cols = 4 + rng.int(3), cell = w / CGFloat(cols), rows = Int(h / cell) + 1
        for r in 0..<rows { for k in 0..<cols {
            let rect = CGRect(x: a.minX + CGFloat(k) * cell, y: a.minY + CGFloat(r) * cell, width: cell, height: cell).insetBy(dx: cell * 0.04, dy: cell * 0.04)
            switch rng.int(9) {
            case 0: fill(c, rect, acc)
            case 1: fill(c, rect, alt)
            case 2: disc(c, rect.midX, rect.midY, rect.width / 2, ink)
            case 3: poly(c, [rect.origin, CGPoint(x: rect.maxX, y: rect.minY), CGPoint(x: rect.minX, y: rect.maxY)], hex(p[1], 0.85))
            default: break
            }
        } }
    case 2: // triad of rotated squares
        let r = u * rng.range(0.2, 0.26), x = cx - r * 0.55, y = cy
        diamond(c, x, y - r * 1.12, r, acc)
        diamond(c, x + r * 1.15, y, r, ink)
        diamond(c, x, y + r * 1.12, r, alt)
    case 3: // ridge lines: stacked waveforms
        let n = 34
        let peak = a.minX + w * rng.range(0.35, 0.65)
        for i in 0..<n {
            let base = a.minY + h * 0.14 + CGFloat(i) * h * 0.74 / CGFloat(n)
            let path = CGMutablePath(); path.move(to: CGPoint(x: a.minX + w * 0.08, y: base))
            var x = a.minX + w * 0.08
            while x < a.maxX - w * 0.08 {
                x += w * 0.018
                let env = exp(-pow((x - peak) / (w * 0.16), 2))
                path.addLine(to: CGPoint(x: x, y: base - env * rng.range(0, h * 0.11) - rng.range(0, h * 0.004)))
            }
            c.setStrokeColor(i % 11 == 5 ? acc : hex(p[1], 0.9)); c.setLineWidth(max(1, u * 0.0035))
            c.addPath(path); c.strokePath()
        }
    case 4: // horizon: sun over ruled water
        let y = a.minY + h * rng.range(0.52, 0.62)
        disc(c, cx + rng.range(-0.2, 0.2) * w, y - u * 0.08, u * rng.range(0.22, 0.3), acc)
        fill(c, CGRect(x: a.minX, y: y, width: w, height: a.maxY - y), alt)
        var ly = y + h * 0.015, t = max(1, h * 0.004)
        while ly < a.maxY { fill(c, CGRect(x: a.minX, y: ly, width: w, height: t), ground); ly += t * 4.2; t *= 1.16 }
    case 5: // timing bars
        var x = a.minX + w * 0.07
        while x < a.maxX - w * 0.07 {
            let bw = w * [0.012, 0.022, 0.045, 0.07][rng.int(4)]
            let top = a.minY + h * rng.range(0.08, 0.4), bottom = a.maxY - h * rng.range(0.08, 0.4)
            let col = [ink, ink, acc, alt][rng.int(4)]
            fill(c, CGRect(x: x, y: top, width: bw, height: bottom - top), col)
            x += bw + w * 0.018
        }
    case 6: // dot field with a pressed centre
        let step = u / 17
        let px = cx + rng.range(-0.2, 0.2) * w, py = cy + rng.range(-0.2, 0.2) * h
        var y = a.minY + step
        while y < a.maxY {
            var x = a.minX + step
            while x < a.maxX {
                let d = hypot(x - px, y - py) / u
                disc(c, x, y, step * max(0.08, 0.5 - d * 0.62), d < 0.22 ? acc : ink)
                x += step
            }
            y += step
        }
    case 7: // diagonal hazard sash
        c.saveGState(); c.translateBy(x: cx, y: cy); c.rotate(by: -.pi / 4)
        let band = u * 0.085
        for i in -4...4 { fill(c, CGRect(x: -u * 1.5, y: CGFloat(i) * band * 2, width: u * 3, height: band), i == 0 ? acc : (abs(i) < 3 ? ink : hex(p[1], 0.25))) }
        c.restoreGState()
        disc(c, cx, cy, u * 0.19, ground); ring(c, cx, cy, u * 0.19, u * 0.012, ink); disc(c, cx, cy, u * 0.055, alt)
    case 8: // isometric stack
        let s = u * 0.13
        func cube(_ x: CGFloat, _ y: CGFloat) {
            let dx = s * 0.866, dy = s * 0.5
            poly(c, [CGPoint(x: x, y: y - s), CGPoint(x: x + dx, y: y - dy), CGPoint(x: x, y: y), CGPoint(x: x - dx, y: y - dy)], ink)
            poly(c, [CGPoint(x: x - dx, y: y - dy), CGPoint(x: x, y: y), CGPoint(x: x, y: y + s), CGPoint(x: x - dx, y: y + dy)], acc)
            poly(c, [CGPoint(x: x + dx, y: y - dy), CGPoint(x: x, y: y), CGPoint(x: x, y: y + s), CGPoint(x: x + dx, y: y + dy)], alt)
        }
        for r in 0..<4 { for k in 0..<(4 - r) {
            cube(cx + (CGFloat(k) - CGFloat(3 - r) / 2) * s * 1.732, cy + s * 2.2 - CGFloat(r) * s * 1.5)
        } }
    default: // quarter arcs tiling
        let cell = w / 3, rows = Int(h / cell) + 1
        for r in 0..<rows { for k in 0..<3 {
            let rect = CGRect(x: a.minX + CGFloat(k) * cell, y: a.minY + CGFloat(r) * cell, width: cell, height: cell)
            let corner = rng.int(4)
            let o = CGPoint(x: corner % 2 == 0 ? rect.minX : rect.maxX, y: corner < 2 ? rect.minY : rect.maxY)
            c.saveGState(); c.clip(to: rect)
            disc(c, o.x, o.y, cell, [ink, acc, alt, hex(p[1], 0.3)][rng.int(4)])
            disc(c, o.x, o.y, cell * 0.55, ground)
            disc(c, o.x, o.y, cell * 0.22, [ink, acc, alt][rng.int(3)])
            c.restoreGState()
        } }
    }
    c.restoreGState()
}

func line(_ c: CGContext, _ text: String, _ x: CGFloat, _ y: CGFloat, _ size: CGFloat, _ col: CGColor, _ kern: CGFloat = 0, _ name: String = "HelveticaNeue-CondensedBold") {
    let attr: [NSAttributedString.Key: Any] = [
        .font: CTFontCreateWithName(name as CFString, size, nil), .kern: kern,
        NSAttributedString.Key(kCTForegroundColorAttributeName as String): col,
    ]
    let l = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attr))
    c.saveGState(); c.textMatrix = CGAffineTransform(scaleX: 1, y: -1); c.textPosition = CGPoint(x: x, y: y)
    CTLineDraw(l, c); c.restoreGState()
}

func wrap(_ title: String, _ limit: Int) -> [String] {
    var out: [String] = []
    for word in title.uppercased().split(separator: " ") {
        if let last = out.last, last.count + word.count < limit { out[out.count - 1] = last + " " + word }
        else { out.append(String(word)) }
    }
    return out
}

func write(_ c: CGContext, _ path: String, jpeg: Bool) {
    let rep = NSBitmapImageRep(cgImage: c.makeImage()!)
    let data = rep.representation(using: jpeg ? .jpeg : .png, properties: jpeg ? [.compressionFactor: 0.82] : [:])!
    try! data.write(to: URL(fileURLWithPath: path))
}

let args = CommandLine.arguments
let spec = try! JSONDecoder().decode(Spec.self, from: Data(contentsOf: URL(fileURLWithPath: args[1])))
let out = args[2]
try! FileManager.default.createDirectory(atPath: out, withIntermediateDirectories: true)

for (n, item) in spec.posters.enumerated() {
    var rng = Rng(item.id + item.title)
    let p = palettes[(n * 3 + n / 10) % palettes.count]
    let family = (n * 7 + n / 10) % 10

    // Poster: 2:3, artwork above a ruled title block with a catalogue number
    let c = context(684, 1026)
    fill(c, CGRect(x: 0, y: 0, width: 684, height: 1026), hex(p[0]))
    let lines = wrap(item.title, 15)
    let block = CGFloat(lines.count) * 66 + 118
    compose(c, CGRect(x: 0, y: 0, width: 684, height: 1026 - block), family, p, &rng)
    fill(c, CGRect(x: 44, y: 1026 - block, width: 596, height: 3), hex(p[1], 0.8))
    for (i, text) in lines.enumerated() { line(c, text, 42, 1026 - block + 76 + CGFloat(i) * 66, 66, hex(p[1])) }
    fill(c, CGRect(x: 44, y: 970, width: 34, height: 14), hex(p[2]))
    line(c, String(format: "SL-%03d", n + 1), 92, 983, 22, hex(p[1], 0.75), 3)
    line(c, "\(item.year ?? 2026)", 582, 983, 22, hex(p[1], 0.75), 3)
    let small = context(342, 513)
    small.interpolationQuality = .high
    small.saveGState(); small.translateBy(x: 0, y: 513); small.scaleBy(x: 1, y: -1)
    small.draw(c.makeImage()!, in: CGRect(x: 0, y: 0, width: 342, height: 513)); small.restoreGState()
    write(small, "\(out)/\(item.id).jpg", jpeg: true)

    // Backdrop: 16:9, calm left third for scrims and type, composition weighted right
    var brng = Rng(item.id + item.title)
    let b = context(1280, 720)
    fill(b, CGRect(x: 0, y: 0, width: 1280, height: 720), hex(p[0]))
    compose(b, CGRect(x: 500, y: 0, width: 780, height: 720), family, p, &brng)
    // Fade the composition in from the left, so no edge shows behind the app's own scrim
    let ground = hex(p[0])
    let fade = CGGradient(colorsSpace: ground.colorSpace, colors: [ground, ground.copy(alpha: 0)!] as CFArray, locations: [0, 1])!
    b.drawLinearGradient(fade, start: CGPoint(x: 500, y: 0), end: CGPoint(x: 700, y: 0), options: [])
    write(b, "\(out)/\(item.id)b.jpg", jpeg: true)
}

// Channel logos: transparent PNG, one geometric mark plus a condensed name
for (n, item) in spec.logos.enumerated() {
    let accent = [0xE5483B, 0x22C55E, 0x3B82F6, 0xF2C14E, 0x53C3C9, 0x9B7BB8][n % 6] as UInt32
    let c = context(400, 225)
    switch n % 5 {
    case 0: diamond(c, 200, 74, 56, hex(accent))
    case 1: disc(c, 200, 74, 50, hex(accent)); disc(c, 220, 66, 30, hex(0xF4F2EC))
    case 2: for i in 0..<3 { fill(c, CGRect(x: 148 + CGFloat(i) * 38, y: 30 + CGFloat(i) * 14, width: 28, height: 88 - CGFloat(i) * 14), hex(i == 1 ? 0x141417 : accent)) }
    case 3: ring(c, 200, 74, 46, 18, hex(accent)); disc(c, 200, 74, 14, hex(0x141417))
    default: poly(c, [CGPoint(x: 150, y: 122), CGPoint(x: 200, y: 26), CGPoint(x: 250, y: 122)], hex(accent))
    }
    let name = item.title.uppercased()
    let size: CGFloat = name.count > 12 ? 40 : 50
    let font = CTFontCreateWithName("HelveticaNeue-CondensedBold" as CFString, size, nil)
    let width = CTLineGetTypographicBounds(CTLineCreateWithAttributedString(NSAttributedString(string: name, attributes: [.font: font, .kern: 2])), nil, nil, nil)
    line(c, name, (400 - CGFloat(width)) / 2, 188, size, hex(0x141417), 2)
    write(c, "\(out)/\(item.id).png", jpeg: false)
}
