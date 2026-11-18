// The message types (RREnvelope, RRHello, …) are generated at build time from
// runeraid/v1/messages.proto by SwiftProtobufPlugin; this file only exists because SwiftPM
// needs at least one hand-written source in a target.
//
// Re-export SwiftProtobuf so `import RRProto` is enough to call serializedData(),
// init(serializedBytes:) and the JSON APIs.
@_exported import SwiftProtobuf
