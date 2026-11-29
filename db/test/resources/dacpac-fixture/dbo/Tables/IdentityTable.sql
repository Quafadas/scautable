CREATE TABLE [dbo].[IdentityTable] (
    [Id]   INT            IDENTITY (1, 1) NOT NULL,
    [Name] NVARCHAR (100) NOT NULL,
    CONSTRAINT [PK_IdentityTable] PRIMARY KEY CLUSTERED ([Id] ASC)
);
