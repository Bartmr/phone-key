package ssh_agent

import (
	"flag"
	"fmt"
	"net"
	"os"
	"os/exec"
	"strings"

	sshagent "golang.org/x/crypto/ssh/agent"
)

const (
	// DefaultSocketPath is where the agent socket is created when no path is
	// provided.
	DefaultSocketPath = "/tmp/phone-key-ssh-agent.sock"

	// DefaultPort is the phone server port used when none is provided.
	DefaultPort = 8765

	// MinPort and MaxPort bound the allowed phone server port.
	MinPort = 1024
	MaxPort = 65535
)

func Main() {
	port := flag.Int("port", DefaultPort, "phone server port")
	socketPath := flag.String(
		"socket",
		DefaultSocketPath,
		"path where the agent socket is created",
	)
	flag.Parse()

	if *port < MinPort || *port > MaxPort {
		fmt.Fprintf(os.Stderr, "Invalid port %d: must be between %d and %d\n", *port, MinPort, MaxPort)
		os.Exit(1)
	}

	if *socketPath == "" {
		fmt.Fprintln(os.Stderr, "Invalid socket path: must not be empty")
		os.Exit(1)
	}

	if err := ensureAdbForward(*port); err != nil {
		fmt.Fprintf(os.Stderr, "Failed to set up adb forward: %v\n", err)
		os.Exit(1)
	}

	phoneKeyAgent := NewAgent(*port)

	// Remove stale socket file if it exists.
	_ = os.Remove(*socketPath)

	listener, err := net.Listen("unix", *socketPath)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Failed to bind to %s: %v\n", *socketPath, err)
		os.Exit(1)
	}

	fmt.Fprintf(os.Stderr, "SSH agent listening on %s\n", *socketPath)
	fmt.Fprintf(os.Stderr, "Phone server port: %d\n", *port)
	fmt.Fprintf(os.Stderr, "export SSH_AUTH_SOCK=%s\n", *socketPath)

	for {
		conn, err := listener.Accept()
		if err != nil {
			fmt.Fprintf(os.Stderr, "Accept error: %v\n", err)
			continue
		}
		go func() {
			if err := sshagent.ServeAgent(phoneKeyAgent, conn); err != nil {
				fmt.Fprintf(os.Stderr, "Agent serve error: %v\n", err)
			}
		}()
	}
}

// ensureAdbForward makes the phone's server reachable on localhost, forwarding
// the local port to the same port on the device if it is not already forwarded.
func ensureAdbForward(port int) error {
	forwardSpec := fmt.Sprintf("tcp:%d", port)

	out, err := exec.Command("adb", "forward", "--list").Output()
	if err != nil {
		return fmt.Errorf("failed to list adb forwards: %w", err)
	}

	for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
		fields := strings.Fields(line)
		if len(fields) >= 2 && fields[1] == forwardSpec {
			return nil
		}
	}

	if out, err := exec.Command("adb", "forward", forwardSpec, forwardSpec).CombinedOutput(); err != nil {
		return fmt.Errorf("failed to run adb forward: %w: %s", err, strings.TrimSpace(string(out)))
	}

	return nil
}
