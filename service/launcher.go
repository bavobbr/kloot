// Kloot hook transport. No JSON, permission or cloud logic lives in the launcher.
package main

import (
	"bytes"
	"encoding/binary"
	"io"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"time"
)

func start() {
	var cmd *exec.Cmd
	if runtime.GOOS == "windows" {
		cmd = exec.Command(filepath.Join(os.Getenv("SystemRoot"), "System32", "schtasks.exe"), "/Run", "/TN", "Kloot Watch Relay")
	} else {
		cmd = exec.Command("/usr/bin/systemctl", "--user", "start", "--no-block", "kloot.service")
	}
	if cmd.Start() == nil {
		cmd.Process.Release()
	}
}

func main() {
	status := len(os.Args) == 2 && os.Args[1] == "--status"
	wrap := len(os.Args) == 2 && os.Args[1] == "--wrap"
	var data []byte
	if status {
		data = []byte("STATUS")
	} else {
		if len(os.Args) != 1 && !wrap {
			return
		}
		var err error
		data, err = io.ReadAll(io.LimitReader(os.Stdin, 1048577))
		if err != nil || len(data) == 0 || len(data) > 1048576 || string(data) == "STATUS" {
			return
		}
	}
	// Resolve the socket relative to this installed binary, never the hook's working directory.
	exe, err := os.Executable()
	if err != nil {
		return
	}
	path := filepath.Join(filepath.Dir(exe), "relay.sock")
	conn, err := net.DialTimeout("unix", path, time.Second)
	if err != nil && !status && !wrap {
		start()
		for i := 0; i < 30 && err != nil; i++ {
			time.Sleep(100 * time.Millisecond)
			conn, err = net.DialTimeout("unix", path, 250*time.Millisecond)
		}
	}
	if err != nil {
		if status {
			os.Exit(1)
		}
		return
	}
	defer conn.Close()
	// Allow the 30-minute request maximum plus worker setup and cleanup.
	deadline := 32 * time.Minute
	if status {
		deadline = 5 * time.Second
	}
	conn.SetDeadline(time.Now().Add(deadline))
	if wrap {
		data = append([]byte("WRAP\n"), data...)
	}
	if binary.Write(conn, binary.BigEndian, uint32(len(data))) != nil {
		return
	}
	if _, err = conn.Write(data); err != nil {
		return
	}
	var size uint32
	if binary.Read(conn, binary.BigEndian, &size) != nil || size > 2097152 {
		return
	}
	response := make([]byte, size)
	if _, err = io.ReadFull(conn, response); err == nil && size > 0 {
		if wrap {
			if feedback, ok := bytes.CutPrefix(response, []byte("WAKE\n")); ok && len(feedback) > 0 {
				if _, err = os.Stderr.Write(feedback); err == nil {
					os.Exit(2)
				}
			}
			return
		}
		os.Stdout.Write(response)
	}
}
