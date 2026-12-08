import os

# Importing the ASGI entry point constructs the application during test collection.
os.environ.setdefault("AGENT_TOKEN", "synthetic-token-for-unit-tests")
