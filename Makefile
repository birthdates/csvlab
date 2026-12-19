.PHONY: run test bench cli clean

run:
	scala-cli run . -- serve --port 8765

test:
	scala-cli test .

bench:
	scala-cli run . -- bench

cli:
	scala-cli package . -o csvlab --force

clean:
	rm -rf .scala-build .bsp csvlab target
