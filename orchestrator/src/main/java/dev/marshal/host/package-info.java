/**
 * Marshal's boundary with the host operating system: running external tools ({@code ssh-keygen},
 * {@code git}, {@code openssl}) and reading deployment settings from the environment.
 *
 * <p>External tools are always started from an argv list, never through a shell, always with a
 * timeout, and always with stderr captured so that a failure explains itself.
 */
package dev.marshal.host;
