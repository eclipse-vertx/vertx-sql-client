# Running the tests with rootless Podman

The test suite uses [Testcontainers](https://java.testcontainers.org/), which expects Docker by default.
On Linux, rootless [Podman](https://podman.io/) can be used instead, without changing the build.

1. Start the Podman API service and leave it running.
   `--time=0` matters: by default the service stops when idle, which breaks Testcontainers (`Broken pipe`).

   ```bash
   podman system service --time=0 unix://$XDG_RUNTIME_DIR/podman/podman.sock
   ```

2. In the terminal where you build, point Testcontainers to it:

   ```bash
   export DOCKER_HOST=unix://$XDG_RUNTIME_DIR/podman/podman.sock
   export TESTCONTAINERS_RYUK_CONTAINER_PRIVILEGED=true
   ```

3. Run the build as usual, for example `mvn test`.

## Notes

- If Docker is, or was, installed on the same machine, Testcontainers may still pick it up from
  `~/.testcontainers.properties`.
  Force the use of `DOCKER_HOST` with:

  ```bash
  export TESTCONTAINERS_DOCKER_CLIENT_STRATEGY=org.testcontainers.dockerclient.EnvironmentAndSystemPropertyClientProviderStrategy
  ```

- SQL Server 2025 tests need the `cpuset` cgroup controller when the machine's CPU count is not a power of two.
  If rootless Podman rejects it, test another version, for example with `-P MSSQL-2022-latest`.
- When adding a file or directory mount to a test container, pass `SelinuxContext.SHARED`, otherwise the container
  cannot read it on SELinux hosts.
