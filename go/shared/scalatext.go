package shared

import (
	"fmt"
	"reflect"
	"slices"
	"strings"
	"unicode/utf16"

	"mpbuilder/wire"
)

// Error messages of the platform contain Scala's toString of values and list ids in the iteration order of Scala's
// maps. This file reproduces both.

// ShowCase renders a case as Name(field,field), or Name without fields.
func ShowCase[I any](s wire.Sum[I]) string {
	v := reflect.ValueOf(s.V)
	if v.NumField() == 0 {
		return s.CaseName()
	}
	var fields []string
	for _, field := range v.Fields() {
		if field.Kind() == reflect.Slice {
			fields = append(fields, showSet(field))
		} else {
			fields = append(fields, fmt.Sprint(field.Interface()))
		}
	}
	return s.CaseName() + "(" + strings.Join(fields, ",") + ")"
}

func showSet(slice reflect.Value) string {
	items := make([]string, slice.Len())
	for i := range items {
		items[i] = fmt.Sprint(slice.Index(i).Interface())
	}
	name := "Set"
	if len(items) > 4 {
		name = "HashSet"
	}
	return name + "(" + strings.Join(items, ", ") + ")"
}

// ShowSet renders a set as Set(a, b), or HashSet(…) beyond four elements.
func ShowSet[T any](set []T) string { return showSet(reflect.ValueOf(set)) }

// HashOrder sorts (in place) the keys of a Scala HashMap into its iteration order; the order of a key depends on all the others, so
// filter afterwards. The map is a trie over 5-bit groups of the hash, lowest group first, where a node lists its entries before its children. (Scala keeps up to four entries in insertion order instead, which a Go map
// does not know.)
func HashOrder[S ~string](ids []S) []S {
	slices.Sort(ids) // equal hashes: any fixed order
	return trieOrder(ids, 0)
}

func trieOrder[S ~string](ids []S, shift int) []S {
	if len(ids) <= 1 || shift >= 32 {
		return ids
	}
	var buckets [32][]S
	for _, id := range ids {
		slot := scalaHash(string(id)) >> shift & 31
		buckets[slot] = append(buckets[slot], id)
	}
	var entries, children []S
	for _, bucket := range buckets {
		if len(bucket) == 1 {
			entries = append(entries, bucket[0])
		} else {
			children = append(children, trieOrder(bucket, shift+5)...)
		}
	}
	return append(entries, children...)
}

// scalaHash is String.hashCode, scrambled the way HashMap does before it uses the bits.
func scalaHash(s string) uint32 {
	var h uint32
	for _, unit := range utf16.Encode([]rune(s)) {
		h = 31*h + uint32(unit)
	}
	h += ^(h << 9)
	h ^= h >> 14
	h += h << 4
	return h ^ h>>10
}
