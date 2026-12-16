import Foundation
import RRRules

/// Typed access to the game library's local JSON ABI. Network packets use RRProto.
@dynamicMemberLookup
package struct RuleValue {
    package let raw: Any
    package init(_ value: Any?) { raw = value ?? NSNull() }
    package subscript(dynamicMember key: String) -> RuleValue { self[key] }
    package subscript(_ key: String) -> RuleValue { RuleValue((raw as? [String: Any])?[key]) }
    package var optional: RuleValue? { raw is NSNull ? nil : self }
    package var text: String { raw as! String }
    package var string: String? { raw as? String }
    package var number: NSNumber? { raw as? NSNumber }
    package var int: Int { number!.intValue }
    package var long: Int64 { number!.int64Value }
    package var uint: UInt32 { number!.uint32Value }
    package var flag: Bool { number?.boolValue == true }
    package var list: [RuleValue] { (raw as! [Any]).map(RuleValue.init) }
    package var strings: [String] { raw as! [String] }
    package var object: [String: Any] { raw as! [String: Any] }
    package var json: String { String(decoding: try! JSONSerialization.data(withJSONObject: raw, options: [.fragmentsAllowed]), as: UTF8.self) }

    package static func parse(_ text: String) -> RuleValue? {
        (try? JSONSerialization.jsonObject(with: Data(text.utf8), options: [.fragmentsAllowed])).map(RuleValue.init)
    }
}

package typealias RuleCall = (UnsafePointer<CChar>?, Int32) -> UnsafeMutablePointer<CChar>?
package typealias RuleFree = (UnsafeMutablePointer<CChar>?) -> Void

package func nativeResponse(_ request: [String: Any], call: RuleCall, free: RuleFree) -> RuleValue {
    let input = RuleValue(request).json
    guard let ptr = call(input, Int32(input.utf8.count)) else { preconditionFailure("Native rules allocation failed") }
    defer { free(ptr) }
    guard let result = RuleValue.parse(String(cString: ptr)), let value = result.object["value"] else {
        preconditionFailure("Invalid native rules response: " + String(cString: ptr))
    }
    return RuleValue(value)
}

package func gameRule(_ operation: String, _ arguments: [String: Any]) -> RuleValue {
    var request = arguments
    request["op"] = operation
    return nativeResponse(request, call: rr_game_query, free: rr_game_free)
}
