//go:build frpcselftest

package main

import (
	"fmt"
	"os"
	"time"
)

// Linux check without cgo: go run -tags frpcselftest . <frpc.toml> <seconds>
// Starts the service the way the app does, waits, prints the state, stops.
func selfTestMain() {
	if err := func() error { mu.Lock(); defer mu.Unlock(); return start(os.Args[1]) }(); err != nil {
		fmt.Println("start failed:", err)
		os.Exit(1)
	}
	d, _ := time.ParseDuration(os.Args[2] + "s")
	time.Sleep(d)
	s, e := currentState()
	fmt.Printf("state=%d err=%q\n", s, e)
	stop()
	s, e = currentState()
	fmt.Printf("after stop state=%d err=%q\n", s, e)
}
