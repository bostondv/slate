# Contributing to Slate

Bug reports, ideas and pull requests are welcome.

## Report a bug

[Open an issue](https://github.com/bostondv/slate/issues/new/choose) with your TV model, the Slate version (Settings, About) and what you pressed. **Never post your playlist address, username or password**, or a screenshot or log that shows them.

Slate comes with no channels or playlists, and issues asking for them are closed.

## Change something

1. For anything bigger than a small fix, open an issue first, so you don't build something that won't fit.
2. Set up the project as in the [README](README.md#build-it). `tools/mock-provider` serves an invented playlist, so you don't need a real one.
3. Read [AGENTS.md](AGENTS.md) for the rules of the code and the design, and [ARCHITECTURE.md](ARCHITECTURE.md) for how it fits together.
4. Run the [checks](README.md#check-your-change). A change to a screen, focus or the player also needs a look on a TV or emulator, driven with the remote's keys only.
5. Open a pull request and say what you changed, why, and how you checked it. Screenshots help.

Slate stays small. New settings, dependencies and screens need a good reason.

## The licence and the CLA

Slate is under the [GPL, version 3 or later](LICENSE), and so is what you contribute. The first time you open a pull request, a check asks you to sign the [Contributor License Agreement](CLA.md). You keep the copyright in your work. The agreement lets the project also ship it where the GPL alone gets in the way, such as some app stores, and in paid versions, which help pay for the free one.

## Security

Don't open an issue for a vulnerability. See [SECURITY.md](SECURITY.md).
