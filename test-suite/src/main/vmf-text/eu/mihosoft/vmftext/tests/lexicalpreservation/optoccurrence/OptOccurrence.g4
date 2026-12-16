grammar OptOccurrence;

// Repeated optional groups with the same path pattern: each occurrence gets
// its own OptionalState.occurrenceIndex so mixed presence cannot drift.
root: items+=item (',' items+=item)* EOF;

item: 'x' ('(' name=ID ')')? ;

// #80: a single rule holds a dense list of names and a sparse list of suffixes.
segments: (names+=ID suffixes+=INT?)+ ;

ID : [a-zA-Z]+ ;
INT : [0-9]+ ;
WS : [ \t\r\n]+ -> channel(HIDDEN) ;
